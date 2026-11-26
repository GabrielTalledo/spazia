package pe.edu.pucp.tesis.spazia.identity.internal;

import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Claves de identidad (SPEC-003 R11, D-09): AES-256-GCM para los secretos TOTP y HMAC-SHA256 para la cookie temporal del ingreso.
 * Llegan por variable de entorno o del almacén de parámetros; sin ellas (solo desarrollo) se generan por proceso y los secretos
 * cifrados dejan de ser legibles al reiniciar, lo que falla cerrado.
 */
@Component
class SecretKeys {

    private static final Logger LOG = LoggerFactory.getLogger(SecretKeys.class);
    private static final SecureRandom RANDOM = new SecureRandom();

    private final SecretKeySpec aes;
    private final SecretKeySpec hmac;

    SecretKeys(IdentityProperties props) {
        this.aes = new SecretKeySpec(load(props.totpKey(), "SPAZIA_TOTP_KEY"), "AES");
        this.hmac = new SecretKeySpec(load(props.stateKey(), "SPAZIA_STATE_KEY"), "HmacSHA256");
    }

    private static byte[] load(String base64, String name) {
        if (base64 == null || base64.isBlank()) {
            LOG.warn("{} no está configurada: se usa una clave efímera de este proceso (solo desarrollo)", name);
            byte[] k = new byte[32];
            RANDOM.nextBytes(k);
            return k;
        }
        byte[] k = Base64.getDecoder().decode(base64.trim());
        if (k.length != 32) {
            throw new IllegalStateException(name + " debe ser de 32 bytes en base64");
        }
        return k;
    }

    byte[] encrypt(byte[] plain) {
        try {
            byte[] iv = new byte[12];
            RANDOM.nextBytes(iv);
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.ENCRYPT_MODE, aes, new GCMParameterSpec(128, iv));
            byte[] ct = c.doFinal(plain);
            byte[] out = Arrays.copyOf(iv, iv.length + ct.length);
            System.arraycopy(ct, 0, out, iv.length, ct.length);
            return out;
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("No se pudo cifrar", e);
        }
    }

    /** Descifra; si la clave cambió o el dato fue alterado lanza {@link IllegalStateException}. */
    byte[] decrypt(byte[] blob) {
        try {
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.DECRYPT_MODE, aes, new GCMParameterSpec(128, blob, 0, 12));
            return c.doFinal(blob, 12, blob.length - 12);
        } catch (GeneralSecurityException | RuntimeException e) {
            throw new IllegalStateException("No se pudo descifrar", e);
        }
    }

    String mac(String text) {
        try {
            Mac m = Mac.getInstance("HmacSHA256");
            m.init(hmac);
            return Base64.getUrlEncoder().withoutPadding().encodeToString(m.doFinal(text.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("HMAC no disponible", e);
        }
    }
}
