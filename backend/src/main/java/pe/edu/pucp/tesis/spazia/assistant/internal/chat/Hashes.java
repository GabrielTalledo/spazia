package pe.edu.pucp.tesis.spazia.assistant.internal.chat;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.UUID;

/** Huellas SHA-256 para registrar y cachear sin guardar el texto ni el identificador de la persona (SPEC-019 R13, CAMBIO-008). */
public final class Hashes {

    private Hashes() {
    }

    static String sha256(String text) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Valor de {@code metadata.user_id}: estable por persona y no reversible (el identificador es un UUID aleatorio). */
    public static String userKey(UUID user) {
        return sha256("spazia-assistant-user:" + user).substring(0, 32);
    }
}
