package pe.edu.pucp.tesis.spazia.notification.internal.newsletter;

import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** Representaciones del contrato de un boletín y de sus ediciones con sus métricas de entrega (FE-31, FE-99). */
@Component
class NewsletterViews {

    private final JdbcClient jdbc;
    private final JsonMapper json;

    NewsletterViews(JdbcClient jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    Map<String, Object> newsletter(NewsletterStore.Newsletter n) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("newsletter_id", n.id());
        m.put("space_id", n.spaceId());
        m.put("title", n.title());
        m.put("body", n.body());
        m.put("audience", json.readTree(n.audience()));
        m.put("schedule", NewsletterSchedule.fromCron(n.cron()).view());
        m.put("include_latest_bulletin", n.includeBulletin());
        m.put("status", n.status());
        m.put("next_run_at", !n.enabled() || n.nextRunAt() == null ? null : n.nextRunAt().toString());
        m.put("version", n.version());
        return m;
    }

    Map<String, Object> issue(NewsletterStore.Issue i) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("issue_id", i.id());
        m.put("scheduled_for", i.scheduledFor().toString());
        m.put("status", i.status());
        m.put("audience_count", i.audienceCount());
        m.put("delivery", "sent".equals(i.status()) ? delivery(i) : null);
        return m;
    }

    /** Los rebotes quedan nulos si el proveedor no informó ningún estado; omitidos, quienes no recibieron correo. */
    private Map<String, Object> delivery(NewsletterStore.Issue i) {
        return jdbc.sql("SELECT count(DISTINCT recipient_id), "
                        + "count(*) FILTER (WHERE channel = 'platform' AND state = 'sent'), "
                        + "count(*) FILTER (WHERE channel = 'platform' AND read_at IS NOT NULL), "
                        + "count(*) FILTER (WHERE channel = 'email' AND state = 'sent'), "
                        + "count(*) FILTER (WHERE channel = 'email' AND state = 'failed'), "
                        + "count(*) FILTER (WHERE channel = 'email' AND delivery_status = 'bounced'), "
                        + "count(*) FILTER (WHERE channel = 'email' AND delivery_status IN ('delivered', 'bounced', 'complained')), "
                        + "count(*) FILTER (WHERE channel = 'email' AND state IN ('pending', 'pending_budget', 'sending')), "
                        + "count(*) FILTER (WHERE channel = 'email' AND state = 'cancelled'), "
                        + "count(*) FILTER (WHERE channel = 'email') "
                        + "FROM notification WHERE source_kind = 'newsletter' AND source_id = ?")
                .param(i.id())
                .query((rs, n) -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("recipients", rs.getInt(1));
                    m.put("platform_delivered", rs.getInt(2));
                    m.put("platform_read", rs.getInt(3));
                    m.put("email_sent", rs.getInt(4));
                    m.put("email_failed", rs.getInt(5));
                    m.put("email_bounced", rs.getInt(7) == 0 ? null : rs.getInt(6));
                    m.put("email_pending", rs.getInt(8));
                    m.put("email_skipped", rs.getInt(9) + Math.max(0, rs.getInt(1) - rs.getInt(10)));
                    return m;
                })
                .single();
    }
}
