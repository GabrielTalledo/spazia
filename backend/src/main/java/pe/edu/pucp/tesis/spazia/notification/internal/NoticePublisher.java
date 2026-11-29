package pe.edu.pucp.tesis.spazia.notification.internal;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import pe.edu.pucp.tesis.spazia.notification.internal.approval.ApprovalService;

/**
 * Única puerta de publicación de un aviso (FE-34, SPEC-026 R1 y R2): cuenta la audiencia real y, si supera el umbral, lo deja
 * {@code pending_approval} sin encolar nada.
 */
@Component
class NoticePublisher {

    /** {@code recipients} es la audiencia real; {@code held}, si quedó a la espera de aprobación. */
    record Result(boolean held, int recipients) {
    }

    private final JdbcClient jdbc;
    private final NoticeAudiences audiences;
    private final ApprovalService approvals;

    NoticePublisher(JdbcClient jdbc, NoticeAudiences audiences, ApprovalService approvals) {
        this.jdbc = jdbc;
        this.audiences = audiences;
        this.approvals = approvals;
    }

    /** El aviso ya está marcado como publicado en la transacción en curso. */
    Result publish(UUID space, UUID notice, UUID requestedBy, Instant now) {
        return publish(space, notice, () -> requestedBy, now);
    }

    /** Igual, resolviendo al solicitante solo si el aviso queda retenido. */
    Result publish(UUID space, UUID notice, Supplier<UUID> requestedBy, Instant now) {
        Map<UUID, String> people = audiences.of(space, notice, now);
        if (!ApprovalService.requiresApproval(people.size())) {
            return new Result(false, audiences.publish(space, notice, people, now));
        }
        jdbc.sql("UPDATE notice SET status = 'pending_approval', published_at = NULL, rejection_reason = NULL "
                + "WHERE space_id = ? AND notice_id = ?").param(space).param(notice).update();
        approvals.request("notice", notice, space, people.size(), requestedBy.get());
        return new Result(true, people.size());
    }
}
