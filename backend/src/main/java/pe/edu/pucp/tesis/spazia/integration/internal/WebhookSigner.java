package pe.edu.pucp.tesis.spazia.integration.internal;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.Base64;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Firma de las entregas (SPEC-022 R11, ADR-0021): {@code v1,} + base64(HMAC-SHA256(secreto, marca + "." + cuerpo)). La clave HMAC son
 * los bytes UTF-8 del secreto tal como se mostró al administrador, así el receptor la usa sin transformarla.
 */
final class WebhookSigner {

    private WebhookSigner() {
    }

    static String sign(String secret, long timestamp, byte[] body) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            mac.update((timestamp + ".").getBytes(StandardCharsets.UTF_8));
            return "v1," + Base64.getEncoder().encodeToString(mac.doFinal(body));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }
}
