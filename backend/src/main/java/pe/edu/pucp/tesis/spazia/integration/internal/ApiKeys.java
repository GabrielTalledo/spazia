package pe.edu.pucp.tesis.spazia.integration.internal;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Claves de cliente de la API pública (SPEC-022 R1, D-23): {@code spz_<8>.<43>}, con 256 bits de entropía en el secreto. Solo se
 * guardan el prefijo (para encontrar la fila) y el SHA-256 de la clave completa; la comparación es en tiempo constante.
 */
final class ApiKeys {

    private static final SecureRandom RANDOM = new SecureRandom();
    private static final String ALPHABET = "abcdefghijklmnopqrstuvwxyz0123456789";
    private static final Pattern FORMAT = Pattern.compile("^(spz_[a-z0-9]{8})\\.[A-Za-z0-9_-]{43}$");

    record Issued(String key, String prefix, byte[] hash) {
    }

    private ApiKeys() {
    }

    static Issued issue() {
        StringBuilder prefix = new StringBuilder("spz_");
        for (int i = 0; i < 8; i++) {
            prefix.append(ALPHABET.charAt(RANDOM.nextInt(ALPHABET.length())));
        }
        byte[] secret = new byte[32];
        RANDOM.nextBytes(secret);
        String key = prefix + "." + Base64.getUrlEncoder().withoutPadding().encodeToString(secret);
        return new Issued(key, prefix.toString(), hash(key));
    }

    /** Prefijo de una clave bien formada, o {@code null} si el formato no corresponde. */
    static String prefixOf(String key) {
        if (key == null) {
            return null;
        }
        Matcher m = FORMAT.matcher(key);
        return m.matches() ? m.group(1) : null;
    }

    static byte[] hash(String key) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(key.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    static boolean matches(String key, byte[] stored) {
        return stored != null && MessageDigest.isEqual(hash(key), stored);
    }
}
