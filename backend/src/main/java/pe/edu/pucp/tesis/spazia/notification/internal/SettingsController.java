package pe.edu.pucp.tesis.spazia.notification.internal;

import jakarta.servlet.http.HttpServletRequest;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import pe.edu.pucp.tesis.spazia.notification.internal.email.EmailKind;
import pe.edu.pucp.tesis.spazia.shared.AuditRequested;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import pe.edu.pucp.tesis.spazia.shared.Actor;
import pe.edu.pucp.tesis.spazia.shared.Cursor;
import pe.edu.pucp.tesis.spazia.shared.web.FieldIssue;
import pe.edu.pucp.tesis.spazia.shared.web.ProblemFactory;
import tools.jackson.databind.JsonNode;

/**
 * Canal preferido y consentimiento con fecha (FE-30, FE-94, DLT-015) y presupuesto diario de correo para {@code admin} (D-17, CP-37).
 * Elegir correo sin consentimiento vigente responde 422; retirar el consentimiento devuelve el canal preferido a la plataforma.
 */
@RestController
class SettingsController {

    private static final ZoneId LIMA = ZoneId.of("America/Lima");
    private static final Set<String> CHANNELS = Set.of("platform", "email");

    private final NotificationStore store;
    private final JdbcClient jdbc;
    private final ProblemFactory problems;
    private final TransactionTemplate tx;
    private final Clock clock;
    private final int dailyLimit;

    private final EmailPreferences preferences;
    private final ApplicationEventPublisher events;

    SettingsController(NotificationStore store, JdbcClient jdbc, ProblemFactory problems, PlatformTransactionManager transactions, Clock clock,
                       EmailPreferences preferences, ApplicationEventPublisher events,
                       @Value("${spazia.notification.email.daily-budget:80}") int dailyLimit) {
        this.store = store;
        this.preferences = preferences;
        this.events = events;
        this.jdbc = jdbc;
        this.problems = problems;
        this.tx = new TransactionTemplate(transactions);
        this.clock = clock;
        this.dailyLimit = dailyLimit;
    }

    @GetMapping("/api/v1/me/notification-settings")
    ResponseEntity<?> get(HttpServletRequest request) {
        Optional<Actor> me = InboxController.actor();
        return me.isEmpty() ? problems.response(request, 403, null) : ResponseEntity.ok(settings(me.get().userId(), me.get().role()));
    }

    @PutMapping("/api/v1/me/notification-settings")
    ResponseEntity<?> put(@RequestBody JsonNode body, HttpServletRequest request) {
        Optional<Actor> me = InboxController.actor();
        if (me.isEmpty()) {
            return problems.response(request, 403, null);
        }
        List<FieldIssue> issues = new ArrayList<>();
        if (!body.isObject()) {
            issues.add(new FieldIssue("body", "Envía el canal o el consentimiento."));
            return problems.response(request, 400, issues);
        }
        for (String f : body.propertyNames()) {
            if (!"preferred_channel".equals(f) && !"consent".equals(f) && !"email_kinds".equals(f)) {
                issues.add(new FieldIssue(f, "Campo no admitido."));
            }
        }
        String channel = body.has("preferred_channel") ? body.path("preferred_channel").asString("") : null;
        if (channel != null && !CHANNELS.contains(channel)) {
            issues.add(new FieldIssue("preferred_channel", "Elige plataforma o correo."));
        }
        JsonNode consent = body.path("consent");
        if (!consent.isMissingNode()) {
            validateConsent(consent, issues);
        }
        Map<EmailKind, Boolean> kinds = kinds(body.path("email_kinds"), me.get().role(), issues);
        if (kinds == null) {
            return problems.response(request, 400, "kind_not_configurable",
                    List.of(new FieldIssue("email_kinds", "Este tipo de correo no se puede desactivar.")));
        }
        if (!issues.isEmpty()) {
            return problems.response(request, 400, issues);
        }
        UUID user = me.get().userId();
        Instant now = clock.instant();
        Boolean ok = tx.execute(s -> apply(user, channel, consent, now));
        if (!Boolean.TRUE.equals(ok)) {
            return problems.response(request, 422, List.of(new FieldIssue("preferred_channel",
                    "Para recibir avisos por correo primero acepta el aviso de privacidad del correo.")));
        }
        if (!kinds.isEmpty()) {
            kinds.forEach((kind, enabled) -> preferences.set(user, kind, enabled, "preferences", now));
            Map<String, Object> detail = new LinkedHashMap<>();
            kinds.forEach((kind, enabled) -> detail.put(kind.code(), enabled));
            events.publishEvent(new AuditRequested("notification.email_kinds_changed", "app_user", user, null, user, detail));
        }
        return ResponseEntity.ok(settings(user, me.get().role()));
    }

    private static void validateConsent(JsonNode c, List<FieldIssue> issues) {
        if (!c.isObject() || !"email".equals(c.path("channel").asString("")) || !c.path("granted").isBoolean()) {
            issues.add(new FieldIssue("consent", "Indica el canal correo y si aceptas o no."));
            return;
        }
        String version = c.path("notice_version").asString("");
        if (version.isEmpty() || version.length() > 40) {
            issues.add(new FieldIssue("consent.notice_version", "Indica la versión del aviso de privacidad."));
        }
    }

    private boolean apply(UUID user, String channel, JsonNode consent, Instant now) {
        if (!consent.isMissingNode()) {
            jdbc.sql("""
                    INSERT INTO notification_consent (notification_consent_id, app_user_id, channel, granted, decided_at, notice_version)
                    VALUES (?, ?, 'email', ?, ?, ?)
                    """).param(UUID.randomUUID()).param(user).param(consent.path("granted").asBoolean())
                    .param(NotificationStore.utc(now)).param(consent.path("notice_version").asString()).update();
        }
        boolean granted = store.consent(user, "email").orElse(false);
        String target = channel != null ? channel : (!granted && "email".equals(store.preferredChannel(user)) ? "platform" : null);
        if ("email".equals(target) && !granted) {
            return false;
        }
        if (target != null) {
            jdbc.sql("""
                    INSERT INTO channel_preference (app_user_id, preferred_channel, updated_at) VALUES (?, ?, ?)
                    ON CONFLICT (app_user_id) DO UPDATE SET preferred_channel = EXCLUDED.preferred_channel, updated_at = EXCLUDED.updated_at
                    """).param(user).param(target).param(NotificationStore.utc(now)).update();
        }
        return true;
    }

    /** El parte diario solo existe para el personal; la alerta de severidad alta no se configura (R12). */
    private static boolean configurable(EmailKind kind, String role) {
        return kind.configurable() && (kind != EmailKind.DAILY_OPS || !"user".equals(role));
    }

    /** Nulo si se intenta desactivar un tipo no configurable. */
    private static Map<EmailKind, Boolean> kinds(JsonNode list, String role, List<FieldIssue> issues) {
        Map<EmailKind, Boolean> out = new LinkedHashMap<>();
        if (list.isMissingNode()) {
            return out;
        }
        if (!list.isArray()) {
            issues.add(new FieldIssue("email_kinds", "Envía la lista de tipos de correo."));
            return out;
        }
        for (JsonNode item : list) {
            Optional<EmailKind> kind = EmailKind.fromCode(item.path("kind").asString(""));
            if (kind.isEmpty() || !item.path("enabled").isBoolean()) {
                issues.add(new FieldIssue("email_kinds", "Indica el tipo de correo y si lo quieres."));
            } else if (configurable(kind.get(), role)) {
                out.put(kind.get(), item.path("enabled").asBoolean());
            } else if (!item.path("enabled").asBoolean()) {
                return null;
            }
        }
        return out;
    }

    private Map<String, Object> settings(UUID user, String role) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("preferred_channel", store.preferredChannel(user));
        m.put("consents", visible(consents(user, null, 1)));
        Map<EmailKind, Boolean> enabled = preferences.all(user);
        m.put("email_kinds", java.util.Arrays.stream(EmailKind.values()).map(k -> Map.of("kind", k.code(),
                "enabled", enabled.get(k), "configurable", configurable(k, role))).toList());
        return m;
    }

    private List<Map<String, Object>> consents(UUID user, Cursor after, int size) {
        return jdbc.sql("""
                SELECT notification_consent_id, channel, granted, decided_at, notice_version FROM notification_consent
                 WHERE app_user_id = :user
                   AND (CAST(:ts AS timestamptz) IS NULL OR (decided_at, notification_consent_id) < (CAST(:ts AS timestamptz), CAST(:id AS uuid)))
                 ORDER BY decided_at DESC, notification_consent_id DESC LIMIT :size
                """).param("user", user).param("ts", after == null ? null : NotificationStore.utc(after.ts()))
                .param("id", after == null ? null : after.id()).param("size", size).query((rs, n) -> {
                    Map<String, Object> c = new LinkedHashMap<>();
                    c.put("id", rs.getObject(1, UUID.class));
                    c.put("channel", rs.getString(2));
                    c.put("granted", rs.getBoolean(3));
                    c.put("decided_at", rs.getObject(4, OffsetDateTime.class).toInstant().toString());
                    c.put("notice_version", rs.getString(5));
                    return c;
                }).list();
    }

    private static List<Map<String, Object>> visible(List<Map<String, Object>> rows) {
        rows.forEach(r -> r.remove("id"));
        return rows;
    }

    @GetMapping("/api/v1/me/notification-consents")
    ResponseEntity<?> history(@RequestParam(name = "cursor", required = false) String cursor,
                              @RequestParam(name = "limit", required = false) Integer limit, HttpServletRequest request) {
        Optional<Actor> me = InboxController.actor();
        if (me.isEmpty()) {
            return problems.response(request, 403, null);
        }
        int size = limit == null ? 50 : limit;
        Cursor after;
        try {
            after = cursor == null ? null : Cursor.decode(cursor);
        } catch (IllegalArgumentException e) {
            return problems.response(request, 400, List.of(new FieldIssue("cursor", "El cursor no es válido.")));
        }
        if (size < 1 || size > 100) {
            return problems.response(request, 400, List.of(new FieldIssue("limit", "El tamaño de página debe estar entre 1 y 100.")));
        }
        List<Map<String, Object>> rows = new ArrayList<>(consents(me.get().userId(), after, size + 1));
        String next = null;
        if (rows.size() > size) {
            rows = new ArrayList<>(rows.subList(0, size));
            Map<String, Object> last = rows.get(size - 1);
            next = new Cursor(Instant.parse((String) last.get("decided_at")), (UUID) last.get("id")).encode();
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("items", visible(rows));
        body.put("next_cursor", next);
        return ResponseEntity.ok(body);
    }

    @GetMapping("/api/v1/email-budget")
    ResponseEntity<?> budget(HttpServletRequest request) {
        Optional<Actor> me = InboxController.actor();
        if (me.isEmpty() || !"admin".equals(me.get().role())) {
            return problems.response(request, 403, null);
        }
        var day = clock.instant().atZone(LIMA).toLocalDate();
        int[] b = store.budget(day, dailyLimit);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("day", day.toString());
        m.put("daily_limit", b[0]);
        m.put("used", b[1]);
        m.put("pending_budget_count", store.pendingBudgetCount());
        return ResponseEntity.ok(m);
    }
}
