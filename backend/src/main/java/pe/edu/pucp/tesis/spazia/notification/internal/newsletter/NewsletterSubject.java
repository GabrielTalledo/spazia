package pe.edu.pucp.tesis.spazia.notification.internal.newsletter;

import io.micrometer.core.instrument.MeterRegistry;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import pe.edu.pucp.tesis.spazia.notification.internal.Broadcasts;
import pe.edu.pucp.tesis.spazia.notification.internal.approval.ApprovalSubject;
import tools.jackson.databind.json.JsonMapper;

/** Envío de una edición del boletín, directo o tras la aprobación (FE-31, FE-34, SPEC-026 R6 a R8). */
@Component
class NewsletterSubject implements ApprovalSubject {

    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd/MM/yyyy");

    private final NewsletterStore store;
    private final Broadcasts broadcasts;
    private final JdbcClient jdbc;
    private final JsonMapper json;
    private final ObjectProvider<MeterRegistry> meters;

    NewsletterSubject(NewsletterStore store, Broadcasts broadcasts, JdbcClient jdbc, JsonMapper json,
                      ObjectProvider<MeterRegistry> meters) {
        this.store = store;
        this.broadcasts = broadcasts;
        this.jdbc = jdbc;
        this.json = json;
        this.meters = meters;
    }

    @Override
    public String kind() {
        return "newsletter_issue";
    }

    @Override
    public String title(UUID subjectId) {
        return jdbc.sql("SELECT n.title FROM newsletter_issue i JOIN newsletter n ON n.newsletter_id = i.newsletter_id "
                + "WHERE i.issue_id = ?").param(subjectId).query(String.class).optional().orElse("Boletín");
    }

    @Override
    public int dispatch(UUID spaceId, UUID subjectId, Instant now) {
        NewsletterStore.Issue issue = store.issue(subjectId).orElseThrow();
        NewsletterStore.Newsletter n = store.find(spaceId, issue.newsletterId()).orElseThrow();
        return send(n, subjectId, audience(n, now), now);
    }

    @Override
    public void discard(UUID spaceId, UUID subjectId, String outcome, String reason) {
        NewsletterStore.Issue issue = store.issue(subjectId).orElseThrow();
        store.markIssue(subjectId, outcome, issue.audienceCount(), null);
        count(outcome);
    }

    Set<UUID> audience(NewsletterStore.Newsletter n, Instant now) {
        return broadcasts.audience(n.spaceId(), Broadcasts.parseAudience(json.readTree(n.audience())), now);
    }

    int send(NewsletterStore.Newsletter n, UUID issueId, Set<UUID> people, Instant now) {
        String body = n.includeBulletin() ? n.body() + latestBulletin(n.spaceId()) : n.body();
        broadcasts.platformAndEmail(new Broadcasts.Content(n.spaceId(), "newsletter", issueId, "notice_published", n.title(), body,
                "/notices"), people, now);
        store.markIssue(issueId, "sent", people.size(), now);
        count("sent");
        return people.size();
    }

    void count(String status) {
        meters.ifAvailable(m -> m.counter("notification.newsletter.issues", "status", status).increment());
    }

    /** La descarga del PDF es solo del personal, así que se anuncia el periodo del boletín sin enlace al archivo. */
    private String latestBulletin(UUID space) {
        return jdbc.sql("SELECT period_start, period_end FROM report WHERE space_id = ? AND kind = 'bulletin' AND status = 'ready' "
                        + "ORDER BY created_at DESC LIMIT 1")
                .param(space)
                .query((rs, i) -> "\n\nÚltimo boletín del espacio: del " + DATE.format(rs.getObject(1, LocalDate.class))
                        + " al " + DATE.format(rs.getObject(2, LocalDate.class)) + ".")
                .optional().orElse("");
    }
}
