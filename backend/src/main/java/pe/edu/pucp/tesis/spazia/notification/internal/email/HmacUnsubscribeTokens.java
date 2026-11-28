package pe.edu.pucp.tesis.spazia.notification.internal.email;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.Base64;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Token {@code v1.<kid>.<payload>.<firma>} con HMAC-SHA256, vigencia de 60 días y comparación en tiempo constante (ADR-0020).
 * {@code keys} resuelve cada identificador de clave: la activa firma y las anteriores siguen verificando.
 */
public class HmacUnsubscribeTokens implements UnsubscribeTokens {

    static final Duration TTL = Duration.ofDays(60);
    private static final Base64.Encoder ENC = Base64.getUrlEncoder().withoutPadding();

    private final String activeKid;
    private final Function<String, Optional<byte[]>> keys;
    private final JsonMapper json;
    private final SecureRandom random = new SecureRandom();

    public HmacUnsubscribeTokens(String activeKid, Function<String, Optional<byte[]>> keys, JsonMapper json) {
        this.activeKid = activeKid;
        this.keys = keys;
        this.json = json;
    }

    @Override
    public String issue(UUID userId, EmailKind kind, Instant now) {
        byte[] nonce = new byte[12];
        random.nextBytes(nonce);
        return sign(userId, kind, now, nonce);
    }

    @Override
    public String issueFor(UUID userId, EmailKind kind, Instant issuedAt, String batchKey) {
        byte[] nonce = Arrays.copyOf(sha256Bytes("n|" + userId + "|" + kind.code() + "|" + batchKey), 12);
        return sign(userId, kind, issuedAt, nonce);
    }

    private String sign(UUID userId, EmailKind kind, Instant issuedAt, byte[] nonce) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("u", userId.toString());
        payload.put("k", kind.code());
        payload.put("iat", issuedAt.getEpochSecond());
        payload.put("exp", issuedAt.plus(TTL).getEpochSecond());
        payload.put("n", ENC.encodeToString(nonce));
        String signed = "v1." + activeKid + "." + ENC.encodeToString(json.writeValueAsBytes(payload));
        byte[] key = keys.apply(activeKid).orElseThrow(UnknownKey::new);
        return signed + "." + ENC.encodeToString(hmac(key, signed));
    }

    @Override
    public Verified verify(String token, Instant now) {
        String[] p = token == null || token.length() > 1024 ? new String[0] : token.split("[.]", -1);
        if (p.length != 4 || !"v1".equals(p[0]) || !p[1].matches("[A-Za-z0-9_-]{1,32}")) {
            throw new MalformedToken();
        }
        byte[] payload = decode(p[2]);
        byte[] signature = decode(p[3]);
        byte[] key = keys.apply(p[1]).orElseThrow(UnknownKey::new);
        if (!MessageDigest.isEqual(hmac(key, p[0] + "." + p[1] + "." + p[2]), signature)) {
            throw new InvalidToken("invalid_signature");
        }
        JsonNode n;
        EmailKind kind;
        UUID user;
        try {
            n = json.readTree(payload);
            user = UUID.fromString(n.path("u").asString());
            kind = EmailKind.fromCode(n.path("k").asString()).orElseThrow(MalformedToken::new);
        } catch (RuntimeException e) {
            throw new MalformedToken();
        }
        if (n.path("exp").asLong() <= now.getEpochSecond()) {
            throw new InvalidToken("token_expired");
        }
        return new Verified(user, kind, sha256(token), p[1]);
    }

    private static byte[] decode(String s) {
        try {
            return Base64.getUrlDecoder().decode(s);
        } catch (IllegalArgumentException e) {
            throw new MalformedToken();
        }
    }

    private static byte[] hmac(byte[] key, String data) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            return mac.doFinal(data.getBytes(StandardCharsets.US_ASCII));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("HMAC-SHA256 no disponible", e);
        }
    }

    private static String sha256(String value) {
        return HexFormat.of().formatHex(sha256Bytes(value));
    }

    private static byte[] sha256Bytes(String value) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("SHA-256 no disponible", e);
        }
    }
}
