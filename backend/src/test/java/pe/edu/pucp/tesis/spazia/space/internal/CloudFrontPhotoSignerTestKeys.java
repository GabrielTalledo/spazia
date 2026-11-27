package pe.edu.pucp.tesis.spazia.space.internal;

import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.util.Base64;

/** Par RSA efímero para las pruebas de firma de fotos; se genera en el proceso y nunca se guarda. */
final class CloudFrontPhotoSignerTestKeys {

    private static final KeyPair KEYS = generate();

    private CloudFrontPhotoSignerTestKeys() {
    }

    private static KeyPair generate() {
        try {
            KeyPairGenerator gen = KeyPairGenerator.getInstance("RSA");
            gen.initialize(2048);
            return gen.generateKeyPair();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    static KeyPair pair() {
        return KEYS;
    }

    static PrivateKey privateKey() {
        return KEYS.getPrivate();
    }

    static String pem() {
        return "-----" + "BEGIN " + "PRIVATE KEY-----\n" + Base64.getMimeEncoder().encodeToString(KEYS.getPrivate().getEncoded())
                + "\n-----" + "END " + "PRIVATE KEY-----\n";
    }
}
