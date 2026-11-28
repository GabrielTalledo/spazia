package pe.edu.pucp.tesis.spazia.devices.internal.models;

import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Verificación Ed25519 (JDK) de la firma sobre los bytes exactos del manifiesto con la clave pública del entorno (SPEC-023 R3). Solo la
 * clave pública llega al núcleo; sin clave disponible ninguna firma se acepta.
 */
class ManifestVerifier {

    private static final Logger LOG = LoggerFactory.getLogger(ManifestVerifier.class);

    private final Supplier<String> publicKey;
    private volatile PublicKey cached;

    /** {@code publicKey} entrega el PEM o su base64; se lee al primer uso. */
    ManifestVerifier(Supplier<String> publicKey) {
        this.publicKey = publicKey;
    }

    boolean verify(byte[] manifest, byte[] signature) {
        try {
            PublicKey key = key();
            if (key == null) {
                LOG.warn("Sin clave pública de firma de modelos: no se acepta ninguna firma");
                return false;
            }
            Signature verifier = Signature.getInstance("Ed25519");
            verifier.initVerify(key);
            verifier.update(manifest);
            return verifier.verify(signature);
        } catch (GeneralSecurityException | IllegalArgumentException e) {
            LOG.warn("No se pudo verificar la firma del manifiesto", e);
            return false;
        }
    }

    private PublicKey key() throws GeneralSecurityException {
        if (cached == null) {
            String pem = publicKey.get();
            if (pem == null || pem.isBlank()) {
                return null;
            }
            byte[] der = Base64.getDecoder().decode(pem.replaceAll("-----[A-Z ]+-----", "").replaceAll("\\s", ""));
            cached = KeyFactory.getInstance("Ed25519").generatePublic(new X509EncodedKeySpec(der));
        }
        return cached;
    }
}
