package pe.edu.pucp.tesis.spazia.identity.internal;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import pe.edu.pucp.tesis.spazia.audit.AuditTrail;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Segundo factor del administrador (SPEC-003 R11, D-09): TOTP de RFC 6238 (HMAC-SHA1, 6 dígitos, paso de 30 s, ±1 paso), secreto
 * cifrado con AES-GCM, rechazo de un código ya usado, bloqueo de 15 min tras 5 fallos y 10 códigos de recuperación guardados como
 * hash (de un solo uso, de 6 dígitos porque el contrato de {@code verifyTotp} solo acepta ese formato).
 */
@Component
class TotpService {

    enum Result { OK, INVALID, LOCKED, NO_FACTOR }

    /** Resultado de validar: {@code recoveryCodes} solo viene en la primera validación tras enrolar. */
    record Verification(Result result, List<String> recoveryCodes) {
    }

    static final int MAX_FAILURES = 5;
    static final Duration LOCK = Duration.ofMinutes(15);
    private static final long STEP_SECONDS = 30;
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final String BASE32 = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567";

    private final JdbcClient jdbc;
    private final SecretKeys keys;
    private final Clock clock;
    private final TransactionTemplate tx;
    private final AuditTrail audit;
    private final JsonMapper mapper;
    private final IdentityProperties props;

    TotpService(JdbcClient jdbc, SecretKeys keys, Clock clock, TransactionTemplate tx, AuditTrail audit, JsonMapper mapper,
                IdentityProperties props) {
        this.jdbc = jdbc;
        this.keys = keys;
        this.clock = clock;
        this.tx = tx;
        this.audit = audit;
        this.mapper = mapper;
        this.props = props;
    }

    boolean confirmed(UUID userId) {
        return jdbc.sql("SELECT confirmed_at IS NOT NULL FROM totp_factor WHERE app_user_id = ?").param(userId)
                .query(Boolean.class).optional().orElse(false);
    }

    /** Crea (o reemplaza si aún no se confirmó) el factor y devuelve el URI {@code otpauth}; vacío si ya está confirmado. */
    java.util.Optional<String> startEnrollment(UUID userId, String email) {
        return tx.execute(s -> {
            if (confirmed(userId)) {
                return java.util.Optional.<String>empty();
            }
            byte[] secret = new byte[20];
            RANDOM.nextBytes(secret);
            jdbc.sql("""
                    INSERT INTO totp_factor (app_user_id, secret_ciphertext, last_used_step, recovery_codes)
                    VALUES (:u, :c, 0, '[]'::jsonb)
                    ON CONFLICT (app_user_id) DO UPDATE SET secret_ciphertext = :c, last_used_step = 0, failed_attempts = 0,
                                                            locked_until = NULL, recovery_codes = '[]'::jsonb
                    """).param("u", userId).param("c", keys.encrypt(secret)).update();
            String label = enc(props.totpIssuerLabel()) + ":" + enc(email);
            return java.util.Optional.of("otpauth://totp/" + label + "?secret=" + base32(secret) + "&issuer=" + enc(props.totpIssuerLabel())
                    + "&algorithm=SHA1&digits=6&period=30");
        });
    }

    Verification verify(UUID userId, String code) {
        return tx.execute(s -> doVerify(userId, code));
    }

    private Verification doVerify(UUID userId, String code) {
        record Row(byte[] secret, OffsetDateTime confirmedAt, long lastStep, int failed, OffsetDateTime lockedUntil, String recovery) {
        }
        Row row = jdbc.sql("""
                SELECT secret_ciphertext, confirmed_at, last_used_step, failed_attempts, locked_until, recovery_codes::text
                FROM totp_factor WHERE app_user_id = ? FOR UPDATE
                """).param(userId)
                .query((rs, i) -> new Row(rs.getBytes(1), rs.getObject(2, OffsetDateTime.class), rs.getLong(3), rs.getInt(4),
                        rs.getObject(5, OffsetDateTime.class), rs.getString(6)))
                .optional().orElse(null);
        if (row == null) {
            return new Verification(Result.NO_FACTOR, null);
        }
        OffsetDateTime now = OffsetDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
        if (row.lockedUntil() != null && row.lockedUntil().isAfter(now)) {
            return new Verification(Result.LOCKED, null);
        }
        long step = clock.instant().getEpochSecond() / STEP_SECONDS;
        long matched = -1;
        try {
            byte[] secret = keys.decrypt(row.secret());
            for (long candidate = step - 1; candidate <= step + 1; candidate++) {
                if (candidate > row.lastStep() && MessageDigest.isEqual(code(secret, candidate).getBytes(StandardCharsets.US_ASCII),
                        code.getBytes(StandardCharsets.US_ASCII))) {
                    matched = candidate;
                }
            }
        } catch (IllegalStateException e) {
            matched = -1;
        }
        if (matched >= 0) {
            List<String> recovery = null;
            String stored = row.recovery();
            if (row.confirmedAt() == null) {
                recovery = newRecoveryCodes();
                stored = toJson(recovery.stream().map(TotpService::hash).toList());
            }
            jdbc.sql("""
                    UPDATE totp_factor SET last_used_step = :step, failed_attempts = 0, locked_until = NULL,
                           confirmed_at = coalesce(confirmed_at, :now), recovery_codes = CAST(:rc AS jsonb) WHERE app_user_id = :u
                    """).param("step", matched).param("now", now).param("rc", stored).param("u", userId).update();
            return new Verification(Result.OK, recovery);
        }
        if (row.confirmedAt() != null && useRecoveryCode(userId, row.recovery(), code)) {
            jdbc.sql("UPDATE totp_factor SET failed_attempts = 0, locked_until = NULL WHERE app_user_id = ?").param(userId).update();
            audit.user("identity.totp.recovery_used", "app_user", userId, null, userId, Map.of());
            return new Verification(Result.OK, null);
        }
        int failed = row.failed() + 1;
        boolean lock = failed >= MAX_FAILURES;
        jdbc.sql("UPDATE totp_factor SET failed_attempts = :f, locked_until = :l WHERE app_user_id = :u")
                .param("f", lock ? 0 : failed).param("l", lock ? now.plus(LOCK) : null).param("u", userId).update();
        if (lock) {
            audit.system("identity.totp.locked", "app_user", userId, null, Map.of("locked_minutes", LOCK.toMinutes()));
        }
        return new Verification(lock ? Result.LOCKED : Result.INVALID, null);
    }

    private boolean useRecoveryCode(UUID userId, String storedJson, String code) {
        JsonNode arr = mapper.readTree(storedJson);
        String h = hash(code);
        List<String> rest = new ArrayList<>();
        boolean found = false;
        for (JsonNode n : arr) {
            if (!found && MessageDigest.isEqual(n.asString("").getBytes(StandardCharsets.US_ASCII), h.getBytes(StandardCharsets.US_ASCII))) {
                found = true;
            } else {
                rest.add(n.asString(""));
            }
        }
        if (found) {
            jdbc.sql("UPDATE totp_factor SET recovery_codes = CAST(:rc AS jsonb) WHERE app_user_id = :u")
                    .param("rc", toJson(rest)).param("u", userId).update();
        }
        return found;
    }

    /** Código TOTP de un paso de tiempo (RFC 6238 sobre RFC 4226); visible al paquete para que las pruebas generen un código real. */
    static String code(byte[] secret, long step) {
        try {
            Mac mac = Mac.getInstance("HmacSHA1");
            mac.init(new SecretKeySpec(secret, "HmacSHA1"));
            byte[] h = mac.doFinal(ByteBuffer.allocate(8).putLong(step).array());
            int o = h[h.length - 1] & 0x0f;
            int bin = ((h[o] & 0x7f) << 24) | ((h[o + 1] & 0xff) << 16) | ((h[o + 2] & 0xff) << 8) | (h[o + 3] & 0xff);
            return String.format("%06d", bin % 1_000_000);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("HMAC-SHA1 no disponible", e);
        }
    }

    /** Secreto en claro del factor, solo para la orden operativa de sesiones de prueba (ADR-0011). */
    byte[] secretOf(UUID userId) {
        return jdbc.sql("SELECT secret_ciphertext FROM totp_factor WHERE app_user_id = ?").param(userId)
                .query(byte[].class).optional().map(keys::decrypt).orElse(null);
    }

    static String base32(byte[] data) {
        StringBuilder out = new StringBuilder();
        int buffer = 0;
        int bits = 0;
        for (byte b : data) {
            buffer = (buffer << 8) | (b & 0xff);
            bits += 8;
            while (bits >= 5) {
                out.append(BASE32.charAt((buffer >> (bits - 5)) & 31));
                bits -= 5;
            }
        }
        if (bits > 0) {
            out.append(BASE32.charAt((buffer << (5 - bits)) & 31));
        }
        return out.toString();
    }

    private static List<String> newRecoveryCodes() {
        List<String> codes = new ArrayList<>();
        while (codes.size() < 10) {
            String c = String.format("%06d", RANDOM.nextInt(1_000_000));
            if (!codes.contains(c)) {
                codes.add(c);
            }
        }
        return codes;
    }

    private static String hash(String code) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(code.getBytes(StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private String toJson(Object value) {
        return mapper.writeValueAsString(value);
    }

    private static String enc(String s) {
        return java.net.URLEncoder.encode(s, StandardCharsets.UTF_8).replace("+", "%20");
    }
}
