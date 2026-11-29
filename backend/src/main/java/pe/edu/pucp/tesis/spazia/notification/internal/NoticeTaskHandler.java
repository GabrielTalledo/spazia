package pe.edu.pucp.tesis.spazia.notification.internal;

import java.sql.Timestamp;
import java.time.Clock;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import pe.edu.pucp.tesis.spazia.audit.AuditTrail;
import pe.edu.pucp.tesis.spazia.scheduling.ScheduledTaskHandler;
import pe.edu.pucp.tesis.spazia.scheduling.TaskType;
import pe.edu.pucp.tesis.spazia.shared.web.FieldIssue;

/**
 * Manejador del tipo {@code notice} (SD-09, FE-118, SR-01): publica a la hora programada un aviso del espacio que estaba en borrador.
 * Parámetro {@code notice_id}. Es idempotente: si ya está publicado no cambia nada, y uno archivado no se republica (FE-36).
 */
@Component
class NoticeTaskHandler implements ScheduledTaskHandler {

    private final JdbcClient jdbc;
    private final AuditTrail audit;
    private final TransactionTemplate transaction;
    private final Clock clock;
    private final NoticePublisher publisher;

    NoticeTaskHandler(JdbcClient jdbc, AuditTrail audit, TransactionTemplate transaction, Clock clock,
                      NoticePublisher publisher) {
        this.publisher = publisher;
        this.jdbc = jdbc;
        this.audit = audit;
        this.transaction = transaction;
        this.clock = clock;
    }

    @Override
    public TaskType type() {
        return TaskType.NOTICE;
    }

    @Override
    public List<FieldIssue> validate(UUID space, Map<String, Object> params) {
        List<FieldIssue> issues = new ArrayList<>();
        if (space == null) {
            issues.add(new FieldIssue("scope", "La tarea de aviso pertenece a un espacio."));
            return issues;
        }
        UUID id = noticeId(params);
        if (id == null) {
            issues.add(new FieldIssue("params.notice_id", "Indica el aviso que se publicará."));
        } else if (status(space, id) == null) {
            issues.add(new FieldIssue("params.notice_id", "El aviso no existe en este espacio."));
        }
        return issues;
    }

    @Override
    public void run(TaskContext context) {
        UUID space = context.spaceId().orElseThrow(() -> new IllegalArgumentException("La tarea de aviso requiere un espacio."));
        UUID id = noticeId(context.params());
        String status = id == null ? null : status(space, id);
        if (status == null) {
            throw new IllegalArgumentException("El aviso de la tarea ya no existe en este espacio.");
        }
        if (!"draft".equals(status)) {
            return;
        }
        transaction.executeWithoutResult(s -> {
            int n = jdbc.sql("UPDATE notice SET status = 'published', published_at = ? WHERE space_id = ? AND notice_id = ? AND status = 'draft'")
                    .param(Timestamp.from(clock.instant())).param(space).param(id).update();
            if (n > 0) {
                NoticePublisher.Result result = publisher.publish(space, id, () -> author(context.scheduledTaskId()), clock.instant());
                Map<String, Object> detail = new LinkedHashMap<>();
                detail.put("status", result.held() ? "pending_approval" : "published");
                detail.put("recipient_count", result.recipients());
                detail.put("scheduled_task_id", context.scheduledTaskId().toString());
                audit.system(result.held() ? "notice.approval_requested" : "notice.published", "notice", id, space, detail);
            }
        });
    }

    /** Quien programó la tarea figura como solicitante si el aviso necesita aprobación. */
    private UUID author(UUID scheduledTaskId) {
        return jdbc.sql("SELECT created_by FROM scheduled_task WHERE scheduled_task_id = ?").param(scheduledTaskId)
                .query(UUID.class).single();
    }

    private String status(UUID space, UUID id) {
        return jdbc.sql("SELECT status FROM notice WHERE space_id = ? AND notice_id = ?").param(space).param(id)
                .query(String.class).optional().orElse(null);
    }

    private static UUID noticeId(Map<String, Object> params) {
        try {
            return params.get("notice_id") == null ? null : UUID.fromString(String.valueOf(params.get("notice_id")));
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
