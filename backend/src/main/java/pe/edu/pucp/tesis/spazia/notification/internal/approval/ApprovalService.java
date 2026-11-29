package pe.edu.pucp.tesis.spazia.notification.internal.approval;

import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import pe.edu.pucp.tesis.spazia.shared.AuditRequested;

/**
 * Aprobación de envíos masivos (FE-34, SPEC-026 R1 a R5): con más de 200 destinatarios reales nada se encola hasta que un
 * administrador decide; una solicitud sin respuesta en 72 h vence sin enviar.
 */
@Component
public class ApprovalService {

    public static final int THRESHOLD = 200;
    static final Duration TTL = Duration.ofHours(72);

    /** Resultado de una decisión. */
    public enum Decision { DONE, NOT_FOUND, NOT_PENDING }

    private record Pending(UUID id, String kind, UUID subject, UUID space, UUID requestedBy, Instant requestedAt, String status) {
    }

    private final JdbcClient jdbc;
    private final TransactionTemplate tx;
    private final ApplicationEventPublisher events;
    private final ObjectProvider<ApprovalSubject> subjects;
    private final ObjectProvider<MeterRegistry> meters;
    private final Clock clock;

    ApprovalService(JdbcClient jdbc, TransactionTemplate tx, ApplicationEventPublisher events,
                    ObjectProvider<ApprovalSubject> subjects, ObjectProvider<MeterRegistry> meters, Clock clock) {
        this.jdbc = jdbc;
        this.tx = tx;
        this.events = events;
        this.subjects = subjects;
        this.meters = meters;
        this.clock = clock;
    }

    public static boolean requiresApproval(int audience) {
        return audience > THRESHOLD;
    }

    public String title(String kind, UUID subjectId) {
        return subject(kind).title(subjectId);
    }

    /** Registra la solicitud dentro de la transacción de quien publica. */
    public void request(String kind, UUID subjectId, UUID space, int audience, UUID requestedBy) {
        UUID id = UUID.randomUUID();
        jdbc.sql("INSERT INTO send_approval (approval_id, subject_kind, subject_id, space_id, audience_count, requested_by, "
                        + "requested_at, status) VALUES (?, ?, ?, ?, ?, ?, ?, 'pending')")
                .params(id, kind, subjectId, space, audience, requestedBy, utc(clock.instant())).update();
        events.publishEvent(new AuditRequested("send_approval.requested", "send_approval", id, space, requestedBy,
                Map.of("subject_kind", kind, "audience_count", audience)));
        events.publishEvent(new SendApprovalRequested(id, space, kind, title(kind, subjectId), audience));
        count("pending");
    }

    /** Aprueba y envía una sola vez: la fila queda bloqueada hasta confirmar (R3). */
    public Decision approve(UUID approvalId, UUID admin) {
        return tx.execute(s -> {
            Optional<Pending> found = lock(approvalId);
            if (found.isEmpty()) {
                return Decision.NOT_FOUND;
            }
            Pending p = found.get();
            Instant now = clock.instant();
            if (!"pending".equals(p.status())) {
                return Decision.NOT_PENDING;
            }
            if (!p.requestedAt().plus(TTL).isAfter(now)) {
                expireOne(p, now);
                return Decision.NOT_PENDING;
            }
            int sent = subject(p.kind()).dispatch(p.space(), p.subject(), now);
            decide(p, "approved", admin, null, now);
            audit("send_approval.approved", p, admin,
                    Map.of("recipient_count", sent, "self_approved", admin.equals(p.requestedBy())));
            return Decision.DONE;
        });
    }

    public Decision reject(UUID approvalId, UUID admin, String reason) {
        return tx.execute(s -> {
            Optional<Pending> found = lock(approvalId);
            if (found.isEmpty()) {
                return Decision.NOT_FOUND;
            }
            Pending p = found.get();
            if (!"pending".equals(p.status())) {
                return Decision.NOT_PENDING;
            }
            subject(p.kind()).discard(p.space(), p.subject(), "rejected", reason);
            decide(p, "rejected", admin, reason, clock.instant());
            audit("send_approval.rejected", p, admin, Map.of("subject_kind", p.kind()));
            return Decision.DONE;
        });
    }

    /** Retira la solicitud pendiente de un sujeto que se canceló, dentro de la transacción en curso. */
    public void withdraw(String kind, UUID subjectId, String reason) {
        List<UUID> ids = jdbc.sql("SELECT approval_id FROM send_approval WHERE subject_kind = ? AND subject_id = ? "
                + "AND status = 'pending' FOR UPDATE").params(kind, subjectId).query(UUID.class).list();
        ids.forEach(id -> lock(id).ifPresent(p -> {
            subject(kind).discard(p.space(), p.subject(), "cancelled", reason);
            decide(p, "expired", null, reason, clock.instant());
        }));
    }

    @Scheduled(fixedDelayString = "${spazia.notification.approval-sweep-ms:300000}",
            initialDelayString = "${spazia.notification.approval-sweep-ms:300000}")
    void sweep() {
        expire(clock.instant());
    }

    /** Vence lo que ya cumplió el plazo antes de mostrar la bandeja. */
    void expireNow() {
        expire(clock.instant());
    }

    /** Vence las solicitudes de 72 h o más (R4); devuelve cuántas. */
    public int expire(Instant now) {
        return tx.execute(s -> {
            List<UUID> due = jdbc.sql("SELECT approval_id FROM send_approval WHERE status = 'pending' AND requested_at <= ? "
                    + "ORDER BY requested_at FOR UPDATE SKIP LOCKED").param(utc(now.minus(TTL))).query(UUID.class).list();
            due.forEach(id -> lock(id).ifPresent(p -> expireOne(p, now)));
            return due.size();
        });
    }

    private ApprovalSubject subject(String kind) {
        Map<String, ApprovalSubject> all = subjects.stream()
                .collect(Collectors.toMap(ApprovalSubject::kind, Function.identity()));
        return all.get(kind);
    }

    private void expireOne(Pending p, Instant now) {
        String reason = "La aprobación venció sin respuesta.";
        subject(p.kind()).discard(p.space(), p.subject(), "expired", reason);
        decide(p, "expired", null, reason, now);
        audit("send_approval.expired", p, null, Map.of("subject_kind", p.kind()));
    }

    private Optional<Pending> lock(UUID id) {
        return jdbc.sql("SELECT approval_id, subject_kind, subject_id, space_id, requested_by, requested_at, status FROM send_approval "
                        + "WHERE approval_id = ? FOR UPDATE").param(id)
                .query((rs, i) -> new Pending(rs.getObject(1, UUID.class), rs.getString(2), rs.getObject(3, UUID.class),
                        rs.getObject(4, UUID.class), rs.getObject(5, UUID.class),
                        rs.getObject(6, OffsetDateTime.class).toInstant(), rs.getString(7)))
                .optional();
    }

    private void decide(Pending p, String status, UUID admin, String reason, Instant now) {
        jdbc.sql("UPDATE send_approval SET status = ?, decided_by = ?, decided_at = ?, reason = ? WHERE approval_id = ?")
                .params(status, admin, utc(now), reason, p.id()).update();
        events.publishEvent(new SendApprovalDecided(p.id(), status));
        count(status);
    }

    private void audit(String action, Pending p, UUID actor, Map<String, Object> detail) {
        events.publishEvent(new AuditRequested(action, "send_approval", p.id(), p.space(), actor, new LinkedHashMap<>(detail)));
    }

    private void count(String status) {
        meters.ifAvailable(m -> m.counter("notification.approval", "status", status).increment());
    }

    private static OffsetDateTime utc(Instant t) {
        return t.atOffset(ZoneOffset.UTC);
    }
}
