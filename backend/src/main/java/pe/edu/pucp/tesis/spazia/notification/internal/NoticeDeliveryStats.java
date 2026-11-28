package pe.edu.pucp.tesis.spazia.notification.internal;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Métricas de entrega por aviso en una sola consulta (SPEC-021 R7, FE-99); los rebotes quedan nulos si el proveedor no informa.
 * Omitidos por preferencia: correos cancelados más las personas del aviso con correo a las que no se les planificó ninguno.
 */
@Component
class NoticeDeliveryStats {

    private final JdbcClient jdbc;

    NoticeDeliveryStats(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    Map<String, Object> of(UUID notice) {
        return of(java.util.List.of(notice)).get(notice);
    }

    /** Métricas de cada aviso pedido que exista o que tenga notificaciones; los ausentes no aparecen. */
    Map<UUID, Map<String, Object>> of(Collection<UUID> notices) {
        Map<UUID, Map<String, Object>> out = new LinkedHashMap<>();
        if (notices.isEmpty()) {
            return out;
        }
        jdbc.sql("""
                        SELECT ids.id,
                               count(DISTINCT x.recipient_id),
                               count(*) FILTER (WHERE x.channel = 'platform' AND x.state = 'sent'),
                               count(*) FILTER (WHERE x.channel = 'platform' AND x.read_at IS NOT NULL),
                               count(*) FILTER (WHERE x.channel = 'email' AND x.state = 'sent'),
                               count(*) FILTER (WHERE x.channel = 'email' AND x.state = 'failed'),
                               count(*) FILTER (WHERE x.channel = 'email' AND x.delivery_status = 'bounced'),
                               count(*) FILTER (WHERE x.channel = 'email' AND x.delivery_status IN ('delivered', 'bounced', 'complained')),
                               count(*) FILTER (WHERE x.channel = 'email' AND x.state IN ('pending', 'pending_budget', 'sending')),
                               count(*) FILTER (WHERE x.channel = 'email' AND x.state = 'cancelled')
                                 + (SELECT count(*) FROM notice_recipient r JOIN notice n ON n.notice_id = r.notice_id
                                     WHERE r.notice_id = ids.id AND n.send_email AND NOT r.email_planned)
                          FROM (SELECT notice_id AS id FROM notice WHERE notice_id IN (:notices)
                                UNION
                                SELECT source_id FROM notification WHERE source_kind = 'notice' AND source_id IN (:notices)) ids
                          LEFT JOIN notification x ON x.source_kind = 'notice' AND x.source_id = ids.id
                         GROUP BY ids.id
                        """)
                .param("notices", notices)
                .query(rs -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("recipients", rs.getInt(2));
                    m.put("platform_delivered", rs.getInt(3));
                    m.put("platform_read", rs.getInt(4));
                    m.put("email_sent", rs.getInt(5));
                    m.put("email_failed", rs.getInt(6));
                    m.put("email_bounced", rs.getInt(8) == 0 ? null : rs.getInt(7));
                    m.put("email_pending", rs.getInt(9));
                    m.put("email_skipped", rs.getInt(10));
                    out.put(rs.getObject(1, UUID.class), m);
                });
        return out;
    }
}
