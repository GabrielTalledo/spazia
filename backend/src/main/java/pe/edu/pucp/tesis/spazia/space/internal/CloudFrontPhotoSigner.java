package pe.edu.pucp.tesis.spazia.space.internal;

import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.time.Instant;
import java.util.Base64;
import software.amazon.awssdk.services.cloudfront.CloudFrontUtilities;

/**
 * Firma URL de CloudFront con política fija para {@code /media/*} (D-22, ADR-0013). Solo firma variantes procesadas bajo
 * {@code media/}: el original en {@code incoming/} lleva el EXIF del autor y no debe salir nunca por la CDN.
 */
final class CloudFrontPhotoSigner {

    static final String MEDIA_PREFIX = "media/";

    private final CloudFrontUtilities utilities = CloudFrontUtilities.create();
    private final String baseUrl;
    private final String keyPairId;
    private final PrivateKey privateKey;

    CloudFrontPhotoSigner(String baseUrl, String keyPairId, PrivateKey privateKey) {
        if (baseUrl == null || !baseUrl.startsWith("https://")) {
            throw new IllegalStateException("La URL base de la CDN de fotos debe usar https.");
        }
        if (keyPairId == null || keyPairId.isBlank()) {
            throw new IllegalStateException("Falta el identificador de la clave pública de la CDN de fotos.");
        }
        this.baseUrl = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
        this.keyPairId = keyPairId;
        this.privateKey = privateKey;
    }

    /** URL firmada que la CDN acepta hasta {@code expires}; rechaza claves fuera de {@code media/} y fechas ya vencidas. */
    String sign(String key, Instant expires) {
        if (key == null || !key.startsWith(MEDIA_PREFIX) || key.contains("..")) {
            throw new IllegalArgumentException("Solo se firman variantes publicadas bajo media/.");
        }
        if (!expires.isAfter(Instant.now())) {
            throw new IllegalArgumentException("La caducidad de la URL firmada ya pasó.");
        }
        String url = baseUrl + "/" + key;
        return utilities.getSignedUrlWithCannedPolicy(
                r -> r.resourceUrl(url).privateKey(privateKey).keyPairId(keyPairId).expirationDate(expires)).url();
    }

    /** Lee una clave RSA en PEM PKCS#8; rechaza PKCS#1 con la indicación para convertirla. Nunca registra el contenido. */
    // Delimitadores armados por partes para no confundirse con una clave real en los escáneres.
    private static final String PEM_BEGIN = "-----" + "BEGIN " + "PRIVATE KEY" + "-----";
    private static final String PEM_END = "-----" + "END " + "PRIVATE KEY" + "-----";

    static PrivateKey parsePrivateKey(String pem) {
        if (pem == null || pem.contains("BEGIN RSA PRIVATE KEY")) {
            throw new IllegalStateException(
                    "La clave de firma de fotos debe estar en PEM PKCS#8 (BEGIN PRIVATE KEY); conviértala con openssl pkcs8 -topk8 -nocrypt.");
        }
        if (!pem.contains(PEM_BEGIN)) {
            throw new IllegalStateException("La clave de firma de fotos no es un PEM PKCS#8.");
        }
        String body = pem.replace(PEM_BEGIN, "").replace(PEM_END, "").replaceAll("\\s", "");
        try {
            return KeyFactory.getInstance("RSA").generatePrivate(new PKCS8EncodedKeySpec(Base64.getDecoder().decode(body)));
        } catch (GeneralSecurityException | IllegalArgumentException e) {
            throw new IllegalStateException("La clave de firma de fotos no es una clave RSA válida.");
        }
    }
}
