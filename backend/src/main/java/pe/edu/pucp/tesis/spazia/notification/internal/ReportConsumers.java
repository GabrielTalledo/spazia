package pe.edu.pucp.tesis.spazia.notification.internal;

import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;
import pe.edu.pucp.tesis.spazia.assistant.AiSpendThresholdReached;
import pe.edu.pucp.tesis.spazia.notification.internal.email.EmailDates;
import pe.edu.pucp.tesis.spazia.notification.internal.email.EmailKind;
import pe.edu.pucp.tesis.spazia.reporting.DailyOpsReports;
import pe.edu.pucp.tesis.spazia.reporting.DailyOpsReportsReady;
import tools.jackson.databind.json.JsonMapper;

/**
 * Entrega el parte diario (un correo por persona con sus espacios, SPEC-021 R13) y avisa al administrador cuando el gasto de IA cruza
 * un umbral (SPEC-020). Idempotente por la clave de cada notificación.
 */
@Component
class ReportConsumers {

    private final JdbcClient jdbc;
    private final NotificationStore store;
    private final EmailPreferences preferences;
    private final ObjectProvider<DailyOpsReports> reports;
    private final JsonMapper json;
    private final Clock clock;

    ReportConsumers(JdbcClient jdbc, NotificationStore store, EmailPreferences preferences, ObjectProvider<DailyOpsReports> reports,
                    JsonMapper json, Clock clock) {
        this.jdbc = jdbc;
        this.store = store;
        this.preferences = preferences;
        this.reports = reports;
        this.json = json;
        this.clock = clock;
    }

    @ApplicationModuleListener
    void onDailyOps(DailyOpsReportsReady event) {
        DailyOpsReports port = reports.getIfAvailable();
        if (port == null) {
            return;
        }
        List<DailyOpsReports.DailyOpsView> views = port.byIds(event.dailyOpsReportIds());
        Map<UUID, List<DailyOpsReports.DailyOpsView>> people = new LinkedHashMap<>();
        for (UUID admin : admins()) {
            people.put(admin, new ArrayList<>(views));
        }
        for (DailyOpsReports.DailyOpsView view : views) {
            jdbc.sql("SELECT sa.app_user_id FROM space_assignment sa JOIN app_user u ON u.app_user_id = sa.app_user_id "
                            + "WHERE sa.space_id = ? AND u.role = 'operator' AND u.status = 'active'")
                    .param(view.spaceId()).query(UUID.class).list()
                    .forEach(u -> people.computeIfAbsent(u, k -> new ArrayList<>()).add(view));
        }
        people.forEach((user, mine) -> {
            if (!mine.isEmpty()) {
                deliver(mine.get(0).spaceId(), "daily_ops", event.runId(), user, EmailKind.DAILY_OPS, "daily_ops",
                        dailyPayload(event, mine));
            }
        });
    }

    private Map<String, Object> dailyPayload(DailyOpsReportsReady event, List<DailyOpsReports.DailyOpsView> mine) {
        List<List<String>> rows = new ArrayList<>();
        List<String> paragraphs = new ArrayList<>();
        for (DailyOpsReports.DailyOpsView v : mine) {
            v.sections().forEach(s -> s.facts().forEach(f ->
                    rows.add(List.of(v.spaceName() + " · " + s.label() + " · " + f.label(), f.formattedValue()))));
            paragraphs.addAll(v.narrative());
        }
        return payload("Parte diario del " + EmailDates.date(event.reportDate()), "Resumen de operación de "
                + String.join(", ", mine.stream().map(DailyOpsReports.DailyOpsView::spaceName).toList()), rows, paragraphs,
                "/ops/comms?tab=daily");
    }

    @ApplicationModuleListener
    void onSpendThreshold(AiSpendThresholdReached e) {
        UUID source = UUID.nameUUIDFromBytes(("ai_spend:" + e.spaceId() + ":" + e.month() + ":" + e.thresholdPct())
                .getBytes(StandardCharsets.UTF_8));
        String body = "El gasto del asistente llegó al " + e.thresholdPct() + " % del tope mensual de "
                + e.capUsd().setScale(2, RoundingMode.HALF_UP) + " USD.";
        List<List<String>> rows = List.of(List.of("Mes", e.month().toString()),
                List.of("Comprometido", e.committedUsd().setScale(2, RoundingMode.HALF_UP) + " USD"));
        for (UUID admin : admins()) {
            deliver(e.spaceId(), "system", source, admin, EmailKind.ALERT, "alert_raised",
                    payload("Gasto del asistente al " + e.thresholdPct() + " %", body, rows, List.of(body), "/admin/ai"));
        }
    }

    private Set<UUID> admins() {
        return Set.copyOf(jdbc.sql("SELECT app_user_id FROM app_user WHERE role = 'admin' AND status = 'active'").query(UUID.class).list());
    }

    private static Map<String, Object> payload(String title, String body, List<List<String>> rows, List<String> paragraphs, String path) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("title", title);
        m.put("body", body);
        m.put("detail", body);
        m.put("rows", rows);
        m.put("paragraphs", paragraphs);
        m.put("path", path);
        return m;
    }

    private void deliver(UUID space, String sourceKind, UUID source, UUID user, EmailKind kind, String template,
                         Map<String, Object> payload) {
        Instant now = clock.instant();
        String body = json.writeValueAsString(payload);
        store.insert(new NotificationStore.NewNotification(space, sourceKind, source, null, user, null, "initial", "platform", "sent",
                now, template, body, kind), now);
        if (store.consent(user, "email").orElse(false) && preferences.enabled(user, kind)) {
            store.insert(new NotificationStore.NewNotification(space, sourceKind, source, null, user, null, "initial", "email",
                    "pending", now, template, body, kind), now);
        }
    }
}
