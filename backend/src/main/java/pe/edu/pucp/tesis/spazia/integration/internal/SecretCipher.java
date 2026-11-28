package pe.edu.pucp.tesis.spazia.integration.internal;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import java.util.UUID;
import java.util.function.Supplier;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.ssm.SsmClient;

/**
 * Cifrado de los secretos de webhook en reposo (SPEC-022 R16): AES-256-GCM con la clave maestra de SSM y el {@code webhook_id} como
 * dato asociado, así un secreto copiado a otra fila no descifra. Sin parámetro (local y pruebas) usa una clave efímera del proceso.
 */
@Component
class SecretCipher {

    private static final Logger LOG = LoggerFactory.getLogger(SecretCipher.class);
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final int IV = 12;

    private final Supplier<byte[]> kek;
    private volatile byte[] cached;

    SecretCipher(IntegrationSettings settings, @Value("${spazia.iot.region:us-east-1}") String region) {
        String parameter = settings.kekParameter();
        if (parameter.isBlank()) {
            byte[] ephemeral = new byte[32];
            RANDOM.nextBytes(ephemeral);
            LOG.info("Secretos de webhook con clave efímera: no hay parámetro de clave maestra configurado");
            this.kek = () -> ephemeral;
        } else {
            this.kek = () -> {
                try (SsmClient ssm = SsmClient.builder().region(Region.of(region)).build()) {
                    String value = ssm.getParameter(r -> r.name(parameter).withDecryption(true)).parameter().value();
                    return Base64.getDecoder().decode(value.strip());
                }
            };
        }
    }

    byte[] encrypt(UUID webhookId, String secret) {
        try {
            byte[] iv = new byte[IV];
            RANDOM.nextBytes(iv);
            byte[] ct = cipher(Cipher.ENCRYPT_MODE, iv, webhookId).doFinal(secret.getBytes(StandardCharsets.UTF_8));
            return ByteBuffer.allocate(IV + ct.length).put(iv).put(ct).array();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("No se pudo cifrar el secreto", e);
        }
    }

    String decrypt(UUID webhookId, byte[] stored) {
        try {
            byte[] iv = Arrays.copyOfRange(stored, 0, IV);
            return new String(cipher(Cipher.DECRYPT_MODE, iv, webhookId).doFinal(stored, IV, stored.length - IV),
                    StandardCharsets.UTF_8);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("No se pudo descifrar el secreto", e);
        }
    }

    private Cipher cipher(int mode, byte[] iv, UUID webhookId) throws GeneralSecurityException {
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(mode, new SecretKeySpec(key(), "AES"), new GCMParameterSpec(128, iv));
        c.updateAAD(webhookId.toString().getBytes(StandardCharsets.UTF_8));
        return c;
    }

    private byte[] key() {
        byte[] k = cached;
        if (k == null) {
            k = kek.get();
            if (k.length != 32) {
                throw new IllegalStateException("La clave maestra de webhooks debe tener 32 bytes");
            }
            cached = k;
        }
        return k;
    }

    /** Secreto nuevo para mostrar una sola vez: {@code whsec_} + 32 bytes aleatorios en base64url. */
    static String newSecret() {
        byte[] raw = new byte[32];
        RANDOM.nextBytes(raw);
        return "whsec_" + Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
    }
}
