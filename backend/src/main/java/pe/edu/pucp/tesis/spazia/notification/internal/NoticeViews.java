package pe.edu.pucp.tesis.spazia.notification.internal;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * Vista de un aviso según quién consulta (FE-36, SPEC-021 R3 y R7): audiencia, plantilla, variables y métricas de entrega son solo
 * para el personal del espacio (INV-05).
 */
@Component
class NoticeViews {

    static final String COLUMNS = "notice_id, kind, title, body, status, published_at, expires_at, audience_kind, "
            + "audience_from, audience_to, send_email, message_template_id, variables::text, origin";

    private final NoticeDeliveryStats stats;
    private final JsonMapper json;

    NoticeViews(NoticeDeliveryStats stats, JsonMapper json) {
        this.stats = stats;
        this.json = json;
    }

    /** Fila de {@link #COLUMNS}; las métricas se completan después, con la consulta de filas ya cerrada. */
    Map<String, Object> row(ResultSet rs, boolean staff) throws SQLException {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("notice_id", rs.getObject(1, UUID.class));
        m.put("kind", rs.getString(2));
        m.put("title", rs.getString(3));
        m.put("body", rs.getString(4));
        m.put("status", rs.getString(5));
        m.put("published_at", iso(rs.getObject(6, OffsetDateTime.class)));
        m.put("expires_at", iso(rs.getObject(7, OffsetDateTime.class)));
        m.put("audience", staff ? audience(rs) : null);
        m.put("send_email", rs.getBoolean(11));
        m.put("template_id", staff ? rs.getObject(12, UUID.class) : null);
        String variables = staff ? rs.getString(13) : null;
        m.put("variables", variables == null ? null : json.readTree(variables));
        m.put("origin", rs.getString(14));
        m.put("delivery", null);
        return m;
    }

    /** Métricas de los avisos ya publicados, con una sola consulta para toda la lista; solo para el personal. */
    List<Map<String, Object>> withDelivery(List<Map<String, Object>> notices, boolean staff) {
        if (staff) {
            List<UUID> published = notices.stream().filter(n -> n.get("published_at") != null)
                    .map(n -> (UUID) n.get("notice_id")).toList();
            Map<UUID, Map<String, Object>> delivery = stats.of(published);
            notices.forEach(n -> n.put("delivery", delivery.get((UUID) n.get("notice_id"))));
        }
        return notices;
    }

    private static Map<String, Object> audience(ResultSet rs) throws SQLException {
        if (rs.getString(8) == null) {
            return null;
        }
        Map<String, Object> audience = new LinkedHashMap<>();
        audience.put("kind", rs.getString(8));
        if (rs.getObject(9) != null) {
            audience.put("from", iso(rs.getObject(9, OffsetDateTime.class)));
            audience.put("to", iso(rs.getObject(10, OffsetDateTime.class)));
        }
        return audience;
    }

    private static String iso(OffsetDateTime t) {
        return t == null ? null : t.withOffsetSameInstant(ZoneOffset.UTC).toString();
    }
}
