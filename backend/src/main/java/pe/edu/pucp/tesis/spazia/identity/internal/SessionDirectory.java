package pe.edu.pucp.tesis.spazia.identity.internal;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import pe.edu.pucp.tesis.spazia.shared.Actor;
import pe.edu.pucp.tesis.spazia.shared.SessionAssurance;
import pe.edu.pucp.tesis.spazia.shared.SessionResolver;

/**
 * Resolución mínima de sesión para las lecturas (SPEC-003 R10, 03 D-09): la base guarda {@code sha256(identificador)} y nunca el
 * identificador; la sesión vale si no está revocada ni vencida (por inactividad o absoluta) y la cuenta sigue activa. El ingreso y la
 * renovación de la sesión son de F2.
 */
@Component
class SessionDirectory implements SessionResolver, SessionAssurance {

    private final JdbcClient jdbc;
    private final Clock clock;

    SessionDirectory(JdbcClient jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    @Override
    public Optional<Actor> resolve(String sessionToken) {
        OffsetDateTime now = OffsetDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
        return jdbc.sql("""
                        SELECT u.app_user_id, u.role
                        FROM user_session s JOIN app_user u ON u.app_user_id = s.app_user_id
                        WHERE s.token_hash = :hash AND s.revoked_at IS NULL AND s.idle_expires_at > :now
                          AND s.absolute_expires_at > :now AND u.status = 'active'
                        """)
                .param("hash", sha256(sessionToken)).param("now", now)
                .query((rs, i) -> new Actor(rs.getObject(1, java.util.UUID.class), rs.getString(2)))
                .optional();
    }

    @Override
    public boolean totpRecent(String sessionToken) {
        OffsetDateTime now = OffsetDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
        return jdbc.sql("""
                        SELECT s.mfa_verified FROM user_session s
                        WHERE s.token_hash = :hash AND s.revoked_at IS NULL AND s.idle_expires_at > :now AND s.absolute_expires_at > :now
                        """)
                .param("hash", sha256(sessionToken)).param("now", now).query(Boolean.class).optional().orElse(false);
    }

    static byte[] sha256(String token) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 no disponible", e);
        }
    }
}
