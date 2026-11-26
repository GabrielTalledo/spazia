package pe.edu.pucp.tesis.spazia.identity.internal;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Escritura de sesiones opacas (SPEC-003 R8, D-09, RNF-13): el identificador aleatorio solo viaja en la cookie y la base guarda su
 * sha256. Inactividad 8 h; límite absoluto 7 días para {@code user} y 12 h para {@code operator} y {@code admin}; máximo 5 por
 * persona (la sexta cierra la más antigua); la sesión de prueba vence en 2 h (ADR-0011).
 */
@Component
class SessionService {

    static final Duration IDLE = Duration.ofHours(8);
    static final Duration ABSOLUTE_USER = Duration.ofDays(7);
    static final Duration ABSOLUTE_STAFF = Duration.ofHours(12);
    static final Duration ABSOLUTE_TEST = Duration.ofHours(2);
    static final int MAX_SESSIONS = 5;
    private static final SecureRandom RANDOM = new SecureRandom();

    private final JdbcClient jdbc;
    private final Clock clock;

    SessionService(JdbcClient jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    /** Abre una sesión nueva y devuelve su identificador opaco; debe llamarse dentro de una transacción. */
    String create(UUID userId, String role, boolean totpPending, boolean test, String ipTrunc, String userAgent) {
        OffsetDateTime now = now();
        Duration absolute = test ? ABSOLUTE_TEST : "user".equals(role) ? ABSOLUTE_USER : ABSOLUTE_STAFF;
        OffsetDateTime absoluteAt = now.plus(absolute);
        OffsetDateTime idleAt = now.plus(IDLE).isAfter(absoluteAt) ? absoluteAt : now.plus(IDLE);
        jdbc.sql("""
                DELETE FROM user_session WHERE token_hash IN (
                    SELECT token_hash FROM user_session WHERE app_user_id = :u ORDER BY created_at DESC, token_hash OFFSET :keep)
                """).param("u", userId).param("keep", MAX_SESSIONS - 1).update();
        String token = newToken();
        jdbc.sql("""
                INSERT INTO user_session (token_hash, app_user_id, created_at, last_seen_at, idle_expires_at, absolute_expires_at,
                                          mfa_verified, totp_pending, ip_trunc, user_agent, is_test)
                VALUES (:h, :u, :now, :now, :idle, :abs, false, :pending, :ip, :ua, :test)
                """)
                .param("h", SessionDirectory.sha256(token)).param("u", userId).param("now", now).param("idle", idleAt)
                .param("abs", absoluteAt).param("pending", totpPending).param("ip", ipTrunc)
                .param("ua", userAgent.length() > 200 ? userAgent.substring(0, 200) : userAgent).param("test", test).update();
        return token;
    }

    /**
     * Rota el identificador al validar el segundo factor (R8): la fila conserva vencimientos y datos, pasa a verificada y recibe un
     * identificador nuevo. Devuelve vacío si la sesión ya no existe.
     */
    java.util.Optional<String> elevate(String oldToken) {
        String token = newToken();
        int n = jdbc.sql("""
                UPDATE user_session SET token_hash = :new, mfa_verified = true, totp_pending = false, mfa_verified_at = :now
                WHERE token_hash = :old AND revoked_at IS NULL AND idle_expires_at > :now AND absolute_expires_at > :now
                """)
                .param("new", SessionDirectory.sha256(token)).param("old", SessionDirectory.sha256(oldToken)).param("now", now()).update();
        return n == 1 ? java.util.Optional.of(token) : java.util.Optional.empty();
    }

    /** Cierre verificable (RNF-13): borra la fila; un uso posterior de la cookie recibe 401. */
    void delete(String token) {
        jdbc.sql("DELETE FROM user_session WHERE token_hash = ?").param(SessionDirectory.sha256(token)).update();
    }

    /** Revocación por cambio de rol o desactivación (R10): borra todas las sesiones de la persona. */
    int deleteAll(UUID userId) {
        return jdbc.sql("DELETE FROM user_session WHERE app_user_id = ?").param(userId).update();
    }

    private OffsetDateTime now() {
        return OffsetDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
    }

    private static String newToken() {
        byte[] b = new byte[32];
        RANDOM.nextBytes(b);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(b);
    }
}
