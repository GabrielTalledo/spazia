package pe.edu.pucp.tesis.spazia.notification.internal;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Métricas de entrega de un aviso (SPEC-021 R7, FE-99); los rebotes quedan nulos si el proveedor no informa. */
@Component
class NoticeDeliveryStats {

    private final JdbcClient jdbc;

    NoticeDeliveryStats(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    Map<String, Object> of(UUID notice) {
        return jdbc.sql("""
                        SELECT count(DISTINCT recipient_id),
                               count(*) FILTER (WHERE channel = 'platform' AND state = 'sent'),
                               count(*) FILTER (WHERE channel = 'platform' AND read_at IS NOT NULL),
                               count(*) FILTER (WHERE channel = 'email' AND state = 'sent'),
                               count(*) FILTER (WHERE channel = 'email' AND state = 'failed'),
                               count(*) FILTER (WHERE channel = 'email' AND delivery_status = 'bounced'),
                               count(*) FILTER (WHERE channel = 'email' AND delivery_status IN ('delivered', 'bounced', 'complained')),
                               count(*) FILTER (WHERE channel = 'email' AND state IN ('pending', 'pending_budget', 'sending')),
                               count(*) FILTER (WHERE channel = 'email' AND state = 'cancelled')
                          FROM notification WHERE source_kind = 'notice' AND source_id = ?
                        """)
                .param(notice)
                .query((rs, i) -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("recipients", rs.getInt(1));
                    m.put("platform_delivered", rs.getInt(2));
                    m.put("platform_read", rs.getInt(3));
                    m.put("email_sent", rs.getInt(4));
                    m.put("email_failed", rs.getInt(5));
                    m.put("email_bounced", rs.getInt(7) == 0 ? null : rs.getInt(6));
                    m.put("email_pending", rs.getInt(8));
                    m.put("email_skipped", rs.getInt(9));
                    return m;
                }).single();
    }
}
