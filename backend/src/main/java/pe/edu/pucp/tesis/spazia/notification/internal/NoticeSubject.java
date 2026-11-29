package pe.edu.pucp.tesis.spazia.notification.internal;

import java.time.Instant;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import pe.edu.pucp.tesis.spazia.notification.internal.approval.ApprovalSubject;

/** Aviso retenido por envío masivo (FE-34): al aprobarse se publica; si no, vuelve a borrador con el motivo. */
@Component
class NoticeSubject implements ApprovalSubject {

    private final JdbcClient jdbc;
    private final NoticeAudiences audiences;

    NoticeSubject(JdbcClient jdbc, NoticeAudiences audiences) {
        this.jdbc = jdbc;
        this.audiences = audiences;
    }

    @Override
    public String kind() {
        return "notice";
    }

    @Override
    public String title(UUID subjectId) {
        return jdbc.sql("SELECT title FROM notice WHERE notice_id = ?").param(subjectId).query(String.class).optional().orElse("Aviso");
    }

    @Override
    public int dispatch(UUID spaceId, UUID subjectId, Instant now) {
        int n = jdbc.sql("UPDATE notice SET status = 'published', published_at = ?, rejection_reason = NULL "
                        + "WHERE space_id = ? AND notice_id = ? AND status = 'pending_approval'")
                .param(NotificationStore.utc(now)).param(spaceId).param(subjectId).update();
        return n == 0 ? 0 : audiences.publish(spaceId, subjectId, audiences.of(spaceId, subjectId, now), now);
    }

    @Override
    public void discard(UUID spaceId, UUID subjectId, String outcome, String reason) {
        jdbc.sql("UPDATE notice SET status = 'draft', rejection_reason = ? WHERE space_id = ? AND notice_id = ? "
                + "AND status = 'pending_approval'").param(reason).param(spaceId).param(subjectId).update();
    }
}
