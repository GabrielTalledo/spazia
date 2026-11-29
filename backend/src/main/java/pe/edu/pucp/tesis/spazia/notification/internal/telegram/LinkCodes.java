package pe.edu.pucp.tesis.spazia.notification.internal.telegram;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Códigos de vínculo (FE-37, SPEC-026 R13): 10 caracteres base32 de Crockford; solo se guarda su SHA-256. */
final class LinkCodes {

    private static final String ALPHABET = "0123456789ABCDEFGHJKMNPQRSTVWXYZ";
    private static final Pattern START = Pattern.compile("/start\\s+([0-9A-HJKMNP-TV-Z]{10})");
    private static final SecureRandom RANDOM = new SecureRandom();

    private LinkCodes() {
    }

    static String create() {
        StringBuilder code = new StringBuilder(10);
        for (int i = 0; i < 10; i++) {
            code.append(ALPHABET.charAt(RANDOM.nextInt(ALPHABET.length())));
        }
        return code.toString();
    }

    /** Código de un mensaje {@code /start <código>}; vacío si es otro mensaje. */
    static Optional<String> fromMessage(String text) {
        Matcher m = START.matcher(text.strip());
        return m.matches() ? Optional.of(m.group(1)) : Optional.empty();
    }

    static byte[] hash(String code) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(code.getBytes(StandardCharsets.US_ASCII));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 no disponible", e);
        }
    }
}
