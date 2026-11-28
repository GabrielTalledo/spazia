package pe.edu.pucp.tesis.spazia.assistant.internal.chat;

import java.sql.Timestamp;
import java.sql.Types;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import pe.edu.pucp.tesis.spazia.shared.Cursor;

/** Conversaciones y mensajes, siempre filtrados por su dueño (FE-74, SPEC-019 R14); caducan a los 30 días. */
@Component
class ConversationStore {

    static final Duration TTL = Duration.ofDays(30);

    record Conversation(UUID id, UUID spaceId, String title, Instant createdAt, Instant expiresAt, int tokensUsed) {

        Map<String, Object> view() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("conversation_id", id.toString());
            m.put("title", title);
            if (spaceId != null) {
                m.put("space_id", spaceId.toString());
            }
            m.put("created_at", createdAt.toString());
            m.put("expires_at", expiresAt.toString());
            return m;
        }
    }

    private static final String SELECT =
            "SELECT ai_conversation_id, space_id, title, created_at, expires_at, tokens_used FROM ai_conversation ";

    private final JdbcClient jdbc;
    private final Clock clock;

    ConversationStore(JdbcClient jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    Conversation create(UUID user, UUID space, String title) {
        Instant now = clock.instant();
        Conversation c = new Conversation(UUID.randomUUID(), space, title, now, now.plus(TTL), 0);
        jdbc.sql("""
                        INSERT INTO ai_conversation (ai_conversation_id, app_user_id, space_id, title, created_at, updated_at,
                                                     expires_at, tokens_used) VALUES (?, ?, ?, ?, ?, ?, ?, 0)""")
                .param(c.id()).param(user).param(new org.springframework.jdbc.core.SqlParameterValue(Types.OTHER, space)).param(title).param(Timestamp.from(now))
                .param(Timestamp.from(now)).param(Timestamp.from(c.expiresAt())).update();
        return c;
    }

    Optional<Conversation> find(UUID user, UUID id) {
        return jdbc.sql(SELECT + "WHERE ai_conversation_id = ? AND app_user_id = ?").params(id, user)
                .query((rs, i) -> new Conversation(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getString(3),
                        rs.getTimestamp(4).toInstant(), rs.getTimestamp(5).toInstant(), rs.getInt(6)))
                .optional();
    }

    List<Conversation> list(UUID user, Cursor after, int limit) {
        Timestamp ts = after == null ? null : Timestamp.from(after.ts());
        return jdbc.sql(SELECT + """
                        WHERE app_user_id = ? AND expires_at > ? AND (?::timestamptz IS NULL OR (created_at, ai_conversation_id) < (?, ?))
                        ORDER BY created_at DESC, ai_conversation_id DESC LIMIT ?""")
                .param(user).param(Timestamp.from(clock.instant())).param(ts).param(ts)
                .param(new org.springframework.jdbc.core.SqlParameterValue(Types.OTHER, after == null ? null : after.id())).param(limit)
                .query((rs, i) -> new Conversation(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getString(3),
                        rs.getTimestamp(4).toInstant(), rs.getTimestamp(5).toInstant(), rs.getInt(6)))
                .list();
    }

    List<Map<String, Object>> messages(UUID conversation) {
        List<Map<String, Object>> out = new ArrayList<>();
        jdbc.sql("""
                        SELECT ai_message_id, role, content, created_at FROM ai_message
                        WHERE ai_conversation_id = ? AND role IN ('user', 'assistant') ORDER BY created_at, ai_message_id""")
                .param(conversation)
                .query(rs -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("message_id", rs.getString(1));
                    m.put("role", rs.getString(2));
                    m.put("content", rs.getString(3));
                    m.put("created_at", rs.getTimestamp(4).toInstant().toString());
                    out.add(m);
                });
        return out;
    }

    UUID addMessage(UUID conversation, String role, String content, Instant at) {
        UUID id = UUID.randomUUID();
        jdbc.sql("INSERT INTO ai_message (ai_message_id, ai_conversation_id, role, content, created_at) VALUES (?, ?, ?, ?, ?)")
                .params(id, conversation, role, content, Timestamp.from(at)).update();
        return id;
    }

    void touch(UUID conversation, UUID space, int tokens) {
        jdbc.sql("UPDATE ai_conversation SET space_id = ?, tokens_used = tokens_used + ?, updated_at = ? WHERE ai_conversation_id = ?")
                .params(space, tokens, Timestamp.from(clock.instant()), conversation).update();
    }

    /** Borra el texto y los resultados; la cuota y los metadatos no dependen de la conversación (R6). */
    boolean delete(UUID user, UUID id) {
        jdbc.sql("DELETE FROM ai_tool_result WHERE ai_conversation_id = ? AND app_user_id = ?").params(id, user).update();
        return jdbc.sql("DELETE FROM ai_conversation WHERE ai_conversation_id = ? AND app_user_id = ?").params(id, user).update() == 1;
    }
}
