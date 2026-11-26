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

    /** Rol con el que se resuelve la sesión del administrador que aún no validó el segundo factor: no coincide con ningún rol de operación. */
    static final String TOTP_PENDING = "totp_pending";

    @Override
    public Optional<Actor> resolve(String sessionToken) {
        OffsetDateTime now = OffsetDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
        byte[] hash = sha256(sessionToken);
        Optional<Actor> actor = jdbc.sql("""
                        SELECT u.app_user_id, u.role, s.totp_pending
                        FROM user_session s JOIN app_user u ON u.app_user_id = s.app_user_id
                        WHERE s.token_hash = :hash AND s.revoked_at IS NULL AND s.idle_expires_at > :now
                          AND s.absolute_expires_at > :now AND u.status = 'active'
                        """)
                .param("hash", hash).param("now", now)
                .query((rs, i) -> new Actor(rs.getObject(1, java.util.UUID.class), rs.getBoolean(3) ? TOTP_PENDING : rs.getString(2)))
                .optional();
        if (actor.isPresent()) {
            // Renovación deslizante de la inactividad, como mucho una vez por minuto y sin pasar del límite absoluto.
            jdbc.sql("""
                    UPDATE user_session SET last_seen_at = :now, idle_expires_at = least(:idle, absolute_expires_at)
                    WHERE token_hash = :hash AND last_seen_at < :minute
                    """)
                    .param("now", now).param("idle", now.plus(SessionService.IDLE)).param("hash", hash).param("minute", now.minusMinutes(1))
                    .update();
        }
        return actor;
    }

    /** TOTP reciente (R11): segundo factor verificado en esta sesión hace menos de 10 min; sin instante guardado cuenta la creación. */
    @Override
    public boolean totpRecent(String sessionToken) {
        OffsetDateTime now = OffsetDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
        return jdbc.sql("""
                        SELECT s.mfa_verified AND coalesce(s.mfa_verified_at, s.created_at) > :recent FROM user_session s
                        WHERE s.token_hash = :hash AND s.revoked_at IS NULL AND s.idle_expires_at > :now AND s.absolute_expires_at > :now
                        """)
                .param("hash", sha256(sessionToken)).param("now", now).param("recent", now.minus(TOTP_VALIDITY))
                .query(Boolean.class).optional().orElse(false);
    }

    static final java.time.Duration TOTP_VALIDITY = java.time.Duration.ofMinutes(10);

    static byte[] sha256(String token) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 no disponible", e);
        }
    }
}
