package pe.edu.pucp.tesis.spazia.notification.internal;

import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import pe.edu.pucp.tesis.spazia.notification.internal.email.EmailKind;

/**
 * Preferencias por tipo de correo y registro de bajas usadas (SPEC-021 R12, R14, ADR-0020). Sin fila, el tipo está activo.
 * La purga de 180 días solo borra el rastro del token: la preferencia permanece.
 */
@Component
class EmailPreferences {

    static final Duration TOKEN_USE_RETENTION = Duration.ofDays(180);

    private final JdbcClient jdbc;

    EmailPreferences(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    Map<EmailKind, Boolean> all(UUID user) {
        Map<EmailKind, Boolean> out = new HashMap<>();
        for (EmailKind k : EmailKind.values()) {
            out.put(k, true);
        }
        jdbc.sql("SELECT kind, enabled FROM email_kind_preference WHERE app_user_id = ?").param(user)
                .query((rs, i) -> Map.entry(rs.getString(1), rs.getBoolean(2))).list()
                .forEach(e -> EmailKind.fromCode(e.getKey()).ifPresent(k -> out.put(k, e.getValue() || !k.configurable())));
        return out;
    }

    boolean enabled(UUID user, EmailKind kind) {
        return all(user).get(kind);
    }

    void set(UUID user, EmailKind kind, boolean enabled, String source, Instant now) {
        jdbc.sql("""
                INSERT INTO email_kind_preference (app_user_id, kind, enabled, source, updated_at) VALUES (?, ?, ?, ?, ?)
                ON CONFLICT (app_user_id, kind) DO UPDATE SET enabled = excluded.enabled, source = excluded.source,
                       updated_at = excluded.updated_at
                """).param(user).param(kind.code()).param(enabled).param(source).param(NotificationStore.utc(now)).update();
    }

    boolean accountExists(UUID user) {
        return jdbc.sql("SELECT count(*) FROM app_user WHERE app_user_id = ?").param(user).query(Integer.class).single() > 0;
    }

    boolean tokenUsed(String hash) {
        return jdbc.sql("SELECT count(*) FROM email_unsubscribe_token_use WHERE token_hash = ?").param(hash).query(Integer.class)
                .single() > 0;
    }

    /** Falso si el token ya se había aplicado. */
    boolean recordUse(String hash, UUID user, EmailKind kind, String kid, Instant now) {
        return jdbc.sql("""
                INSERT INTO email_unsubscribe_token_use (token_hash, app_user_id, kind, kid, used_at) VALUES (?, ?, ?, ?, ?)
                ON CONFLICT DO NOTHING
                """).param(hash).param(user).param(kind.code()).param(kid).param(NotificationStore.utc(now)).update() == 1;
    }

    int purgeTokenUses(Instant now) {
        return jdbc.sql("DELETE FROM email_unsubscribe_token_use WHERE used_at < ?")
                .param(NotificationStore.utc(now.minus(TOKEN_USE_RETENTION))).update();
    }
}
