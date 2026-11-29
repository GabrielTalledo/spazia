package pe.edu.pucp.tesis.spazia.notification.internal.newsletter;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import pe.edu.pucp.tesis.spazia.notification.internal.approval.ApprovalService;
import pe.edu.pucp.tesis.spazia.scheduling.ScheduledTaskHandler;
import pe.edu.pucp.tesis.spazia.scheduling.TaskType;
import pe.edu.pucp.tesis.spazia.shared.web.FieldIssue;

/**
 * Manejador del tipo {@code newsletter} (D-16, NE-06, FE-31): una edición por ventana programada; un boletín cancelado no emite y
 * con más de 200 destinatarios la edición espera aprobación (FE-34). Parámetro {@code newsletter_id}.
 */
@Component
class NewsletterTaskHandler implements ScheduledTaskHandler {

    private final NewsletterStore store;
    private final NewsletterSubject subject;
    private final ApprovalService approvals;
    private final TransactionTemplate transaction;
    private final Clock clock;

    NewsletterTaskHandler(NewsletterStore store, NewsletterSubject subject, ApprovalService approvals,
                          TransactionTemplate transaction, Clock clock) {
        this.store = store;
        this.subject = subject;
        this.approvals = approvals;
        this.transaction = transaction;
        this.clock = clock;
    }

    @Override
    public TaskType type() {
        return TaskType.NEWSLETTER;
    }

    @Override
    public List<FieldIssue> validate(UUID space, Map<String, Object> params) {
        UUID id = newsletterId(params);
        boolean known = space != null && id != null && store.find(space, id).isPresent();
        return known ? List.of() : List.of(new FieldIssue("params.newsletter_id", "El boletín no existe en este espacio."));
    }

    @Override
    public void run(TaskContext context) {
        UUID id = newsletterId(context.params());
        if (id == null) {
            throw new IllegalArgumentException("La tarea de boletín no indica cuál enviar.");
        }
        transaction.executeWithoutResult(s -> store.findAndLock(id)
                .filter(n -> "active".equals(n.status()) && n.taskId().equals(context.scheduledTaskId()))
                .ifPresent(n -> store.openIssue(n, context.scheduledFor(), context.taskRunId())
                        .ifPresent(issue -> emit(n, issue))));
    }

    private void emit(NewsletterStore.Newsletter n, UUID issue) {
        Instant now = clock.instant();
        Set<UUID> people = subject.audience(n, now);
        if (ApprovalService.requiresApproval(people.size())) {
            store.markIssue(issue, "pending_approval", people.size(), null);
            approvals.request("newsletter_issue", issue, n.spaceId(), people.size(), n.createdBy());
            subject.count("pending_approval");
        } else {
            subject.send(n, issue, people, now);
        }
    }

    private static UUID newsletterId(Map<String, Object> params) {
        try {
            return params.get("newsletter_id") == null ? null : UUID.fromString(String.valueOf(params.get("newsletter_id")));
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
