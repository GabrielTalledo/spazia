package pe.edu.pucp.tesis.spazia.notification.internal;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import pe.edu.pucp.tesis.spazia.assistant.api.ProposedActionHandler;
import pe.edu.pucp.tesis.spazia.audit.AuditTrail;
import pe.edu.pucp.tesis.spazia.booking.ClosureCommands;
import pe.edu.pucp.tesis.spazia.notification.internal.approval.ApprovalService;
import pe.edu.pucp.tesis.spazia.shared.SpaceAccessPolicy;
import pe.edu.pucp.tesis.spazia.space.SpaceDirectory;
import tools.jackson.databind.json.JsonMapper;

/**
 * Publicar un aviso confirmado (T-21 {@code create_notice}; SPEC-028 §2.2, R11, R15, FE-75, INV-09, INV-05): al confirmar crea un aviso
 * de origen {@code assistant} y lo publica por la única puerta de publicación (con su aprobación por audiencia) o lo deja en borrador
 * con la tarea que lo publicará a la hora pedida. La validación previa no escribe nada.
 */
@Component
class NoticeActionHandler implements ProposedActionHandler {

    private static final Set<String> STAFF = Set.of("operator", "admin");
    private static final Map<String, String> TITLES = Map.of("info", "Aviso", "closure", "Cierre", "maintenance", "Mantenimiento",
            "event", "Evento");
    private static final DateTimeFormatter HOUR = DateTimeFormatter.ofPattern("dd/MM HH:mm");
    private static final int LINE = 150;

    private final SpaceAccessPolicy policy;
    private final SpaceDirectory spaces;
    private final NoticeAudiences audiences;
    private final NoticePublisher publisher;
    private final JdbcClient jdbc;
    private final AuditTrail audit;
    private final JsonMapper json;
    private final ClosureCommands closures;

    NoticeActionHandler(SpaceAccessPolicy policy, SpaceDirectory spaces, NoticeAudiences audiences, NoticePublisher publisher,
                        JdbcClient jdbc, AuditTrail audit, JsonMapper json, ClosureCommands closures) {
        this.policy = policy;
        this.spaces = spaces;
        this.audiences = audiences;
        this.publisher = publisher;
        this.jdbc = jdbc;
        this.audit = audit;
        this.json = json;
        this.closures = closures;
    }

    @Override
    public ActionKind kind() {
        return ActionKind.NOTICE;
    }

    @Override
    public Preview preview(ActionRequest r) {
        authorize(r);
        NoticeActionInput in = NoticeActionInput.read(r.params(), json);
        if (in.closureId() != null && !closures.closureExists(r.spaceId(), in.closureId())) {
            throw new ActionRejected("target_not_found", NoticeActionInput.CLOSURE_MISSING);
        }
        if (in.publishAt() != null && !in.publishAt().isAfter(r.now())) {
            throw new ActionRejected("policy_violation", "La hora de publicación debe ser futura.");
        }
        int people = audiences.resolve(r.spaceId(), in.audience(), r.now()).size();
        ZoneId zone = spaces.timezone(r.spaceId());
        String when = in.publishAt() == null ? "al confirmar" : "el " + local(in.publishAt(), zone);
        List<String> lines = new ArrayList<>();
        lines.add("Se publicará " + when + " para " + people + (people == 1 ? " persona." : " personas.")
                + (ApprovalService.requiresApproval(people) ? " Antes necesitará aprobación." : ""));
        lines.addAll(wrap("Texto: " + body(in, zone)));
        return new Preview("Publicar aviso", String.join("\n", lines), people);
    }

    @Override
    public Outcome execute(ActionRequest r) {
        authorize(r);
        NoticeActionInput in = NoticeActionInput.read(r.params(), json);
        boolean later = in.publishAt() != null && in.publishAt().isAfter(r.now());
        UUID id = UUID.randomUUID();
        insert(id, r, in, later);
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("origin", "assistant");
        detail.put("kind", in.kind());
        if (later) {
            schedule(id, r, in.publishAt());
            detail.put("status", "draft");
            detail.put("publish_at", in.publishAt().toString());
            audit.user("notice.created", "notice", id, r.spaceId(), r.actorId(), detail);
        } else {
            NoticePublisher.Result sent = publisher.publish(r.spaceId(), id, r.actorId(), r.now());
            detail.put("status", sent.held() ? "pending_approval" : "published");
            detail.put("recipient_count", sent.recipients());
            audit.user(sent.held() ? "notice.approval_requested" : "notice.published", "notice", id, r.spaceId(), r.actorId(), detail);
        }
        return new Outcome("notice", id);
    }

    /** Rol y ámbito vigentes de la sesión que propone o confirma, con la misma política de las rutas de avisos. */
    private void authorize(ActionRequest r) {
        if (policy.check(r.spaceId(), STAFF) != SpaceAccessPolicy.Decision.ALLOWED) {
            throw new ActionRejected("out_of_scope", "No tienes permiso para publicar avisos en este espacio.");
        }
    }

    private void insert(UUID id, ActionRequest r, NoticeActionInput in, boolean later) {
        String title = TITLES.get(in.kind()) + ": " + spaces.name(r.spaceId());
        NoticeAudiences.Audience a = in.audience();
        try {
            jdbc.sql("""
                    INSERT INTO notice (notice_id, space_id, kind, title, body, closure_id, status, published_at, audience_kind,
                                        audience_from, audience_to, send_email, origin)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, false, 'assistant')
                    """)
                    .params(id, r.spaceId(), in.kind(), title.substring(0, Math.min(120, title.length())),
                            body(in, spaces.timezone(r.spaceId())), in.closureId(), later ? "draft" : "published",
                            later ? null : NotificationStore.utc(r.now()), a.kind(),
                            a.from() == null ? null : NotificationStore.utc(a.from()),
                            a.to() == null ? null : NotificationStore.utc(a.to()))
                    .update();
        } catch (DataIntegrityViolationException e) {
            throw new ActionRejected("target_not_found", "El cierre indicado no existe en este espacio.");
        }
    }

    /** Tarea única del tipo {@code notice} (SD-09): la atiende {@link NoticeTaskHandler} a la hora pedida. */
    private void schedule(UUID noticeId, ActionRequest r, Instant at) {
        jdbc.sql("INSERT INTO scheduled_task (scheduled_task_id, scope, space_id, kind, run_at, title, timezone, params, enabled, "
                        + "next_run_at, created_by) VALUES (?, 'space', ?, 'notice', ?, 'Publicar aviso', ?, "
                        + "jsonb_build_object('notice_id', ?::text), TRUE, ?, ?)")
                .params(UUID.randomUUID(), r.spaceId(), NotificationStore.utc(at), spaces.timezone(r.spaceId()).getId(),
                        noticeId.toString(), NotificationStore.utc(at), r.actorId())
                .update();
    }

    private static String body(NoticeActionInput in, ZoneId zone) {
        StringBuilder text = new StringBuilder(in.summary());
        if (in.startsAt() != null) {
            text.append(" Desde el ").append(local(in.startsAt(), zone));
            if (in.endsAt() != null) {
                text.append(" hasta el ").append(local(in.endsAt(), zone));
            }
            text.append('.');
        }
        return text.toString();
    }

    private static String local(Instant at, ZoneId zone) {
        return HOUR.withZone(zone).format(at);
    }

    /** Parte el texto en renglones para la tarjeta de la propuesta (cada consecuencia admite 160 caracteres). */
    private static List<String> wrap(String text) {
        List<String> lines = new ArrayList<>();
        String rest = text.replaceAll("\\s+", " ");
        while (rest.length() > LINE) {
            int cut = rest.lastIndexOf(' ', LINE);
            cut = cut <= 0 ? LINE : cut;
            lines.add(rest.substring(0, cut));
            rest = rest.substring(cut).strip();
        }
        lines.add(rest);
        return lines;
    }
}
