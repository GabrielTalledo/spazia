package pe.edu.pucp.tesis.spazia.notification.internal;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import pe.edu.pucp.tesis.spazia.shared.Cursor;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Bandeja de la plataforma (FE-36): solo los avisos del canal {@code platform} de la persona en sesión, del más reciente al más antiguo,
 * con lectura individual y masiva. Nunca toca los de otra persona (INV-05). Consultas cubiertas por {@code ix_notification_recipient} e
 * {@code ix_notification_unread}.
 */
@Component
class InboxStore {

    private final JdbcClient jdbc;
    private final JsonMapper json;

    InboxStore(JdbcClient jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    /** Página con una fila de más para saber si hay siguiente; el cursor es {@code (created_at, notification_id)}. */
    List<Map<String, Object>> page(UUID userId, boolean unread, Cursor after, int size) {
        return jdbc.sql("""
                SELECT notification_id, source_kind, source_id, stage, payload::text, space_id, created_at, read_at FROM notification
                 WHERE recipient_id = :user AND channel = 'platform' AND (NOT :unread OR read_at IS NULL)
                   AND (CAST(:ts AS timestamptz) IS NULL OR (created_at, notification_id) < (CAST(:ts AS timestamptz), CAST(:id AS uuid)))
                 ORDER BY created_at DESC, notification_id DESC
                 LIMIT :size
                """).param("user", userId).param("unread", unread).param("ts", after == null ? null : NotificationStore.utc(after.ts()))
                .param("id", after == null ? null : after.id()).param("size", size).query((rs, n) -> {
                    JsonNode p = json.readTree(rs.getString(5));
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("notification_id", rs.getObject(1, UUID.class));
                    m.put("source_kind", rs.getString(2));
                    m.put("source_id", rs.getObject(3, UUID.class));
                    m.put("stage", rs.getString(4));
                    m.put("title", p.path("title").asString(""));
                    m.put("body", p.path("body").asString(""));
                    m.put("space_id", rs.getObject(6, UUID.class));
                    m.put("created_at", rs.getObject(7, OffsetDateTime.class).toInstant().toString());
                    OffsetDateTime read = rs.getObject(8, OffsetDateTime.class);
                    m.put("read_at", read == null ? null : read.toInstant().toString());
                    return m;
                }).list();
    }

    /** Marca leída una notificación propia; falso si no existe o es de otra persona (404, DLT-037). */
    boolean markRead(UUID userId, UUID notificationId, Instant now) {
        return jdbc.sql("""
                UPDATE notification SET read_at = COALESCE(read_at, :now)
                 WHERE notification_id = :id AND recipient_id = :user AND channel = 'platform'
                """).param("now", NotificationStore.utc(now)).param("id", notificationId).param("user", userId).update() == 1;
    }

    /** Lectura masiva: las no leídas de la persona, opcionalmente creadas antes de un instante o de un espacio. */
    int markAllRead(UUID userId, Instant before, UUID spaceId, Instant now) {
        return jdbc.sql("""
                UPDATE notification SET read_at = :now
                 WHERE recipient_id = :user AND channel = 'platform' AND read_at IS NULL
                   AND (CAST(:before AS timestamptz) IS NULL OR created_at < CAST(:before AS timestamptz))
                   AND (CAST(:space AS uuid) IS NULL OR space_id = CAST(:space AS uuid))
                """).param("now", NotificationStore.utc(now)).param("user", userId).param("before", NotificationStore.utc(before))
                .param("space", spaceId).update();
    }
}
