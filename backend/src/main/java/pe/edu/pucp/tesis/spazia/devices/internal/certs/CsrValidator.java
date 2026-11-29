package pe.edu.pucp.tesis.spazia.devices.internal.certs;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.X509EncodedKeySpec;
import java.util.Arrays;
import java.util.Base64;
import java.util.UUID;

/**
 * Valida la CSR PKCS#10 de una rotación (ADR-0028 paso 3, INV-06, RG-07): firma propia correcta con ECDSA-SHA256, clave EC P-256 y
 * CN = {@code node_id}. Un lector DER mínimo evita sumar dependencias; solo recorre la estructura que fija RFC 2986.
 */
final class CsrValidator {

    private static final byte[] OID_CN = {0x06, 0x03, 0x55, 0x04, 0x03};
    private static final byte[] OID_EC_KEY = {0x06, 0x07, 0x2A, (byte) 0x86, 0x48, (byte) 0xCE, 0x3D, 0x02, 0x01};
    private static final byte[] OID_P256 = {0x06, 0x08, 0x2A, (byte) 0x86, 0x48, (byte) 0xCE, 0x3D, 0x03, 0x01, 0x07};
    private static final byte[] OID_ECDSA_SHA256 = {0x06, 0x08, 0x2A, (byte) 0x86, 0x48, (byte) 0xCE, 0x3D, 0x04, 0x03, 0x02};

    private CsrValidator() {
    }

    /** Verdadero solo si la CSR es válida para el nodo; cualquier defecto de forma, firma, algoritmo o CN la rechaza. */
    static boolean valid(String pem, UUID nodeId) {
        try {
            byte[] der = decode(pem);
            Tlv request = Tlv.read(der, 0);
            Tlv info = Tlv.read(der, request.content);
            Tlv algorithm = Tlv.read(der, info.end);
            Tlv signature = Tlv.read(der, algorithm.end);
            Tlv version = Tlv.read(der, info.content);
            Tlv subject = Tlv.read(der, version.end);
            Tlv keyInfo = Tlv.read(der, subject.end);
            Tlv keyAlgorithm = Tlv.read(der, keyInfo.content);
            boolean ecP256 = contains(der, keyAlgorithm, OID_EC_KEY) && contains(der, keyAlgorithm, OID_P256);
            if (!ecP256 || !contains(der, algorithm, OID_ECDSA_SHA256) || signature.tag != 0x03
                    || !nodeId.toString().equals(commonName(der, subject))) {
                return false;
            }
            PublicKey key = KeyFactory.getInstance("EC").generatePublic(new X509EncodedKeySpec(Arrays.copyOfRange(der, keyInfo.start, keyInfo.end)));
            Signature verifier = Signature.getInstance("SHA256withECDSA");
            verifier.initVerify(key);
            verifier.update(der, info.start, info.end - info.start);
            // El primer octeto del BIT STRING es el número de bits sin usar.
            return verifier.verify(Arrays.copyOfRange(der, signature.content + 1, signature.end));
        } catch (GeneralSecurityException | RuntimeException e) {
            return false;
        }
    }

    private static byte[] decode(String pem) {
        String body = pem.replace("-----BEGIN CERTIFICATE REQUEST-----", "").replace("-----END CERTIFICATE REQUEST-----", "")
                .replaceAll("\\s", "");
        return Base64.getDecoder().decode(body.getBytes(StandardCharsets.US_ASCII));
    }

    /** Valor del atributo CN del nombre (SEQUENCE de SET de SEQUENCE {OID, valor}); nulo si no lo tiene. */
    private static String commonName(byte[] der, Tlv name) {
        for (int set = name.content; set < name.end; set = Tlv.read(der, set).end) {
            Tlv rdn = Tlv.read(der, set);
            for (int at = rdn.content; at < rdn.end; at = Tlv.read(der, at).end) {
                Tlv attribute = Tlv.read(der, at);
                Tlv oid = Tlv.read(der, attribute.content);
                if (Arrays.equals(Arrays.copyOfRange(der, oid.start, oid.end), OID_CN)) {
                    Tlv value = Tlv.read(der, oid.end);
                    return new String(der, value.content, value.end - value.content, StandardCharsets.UTF_8);
                }
            }
        }
        return null;
    }

    private static boolean contains(byte[] der, Tlv scope, byte[] needle) {
        outer:
        for (int i = scope.start; i <= scope.end - needle.length; i++) {
            for (int j = 0; j < needle.length; j++) {
                if (der[i + j] != needle[j]) {
                    continue outer;
                }
            }
            return true;
        }
        return false;
    }

    /** Un elemento DER: inicio, inicio del contenido y fin (exclusivo). Solo longitudes definidas de hasta 4 octetos. */
    private record Tlv(int tag, int start, int content, int end) {

        static Tlv read(byte[] der, int at) {
            int tag = der[at] & 0xFF;
            int first = der[at + 1] & 0xFF;
            int length;
            int content;
            if (first < 0x80) {
                length = first;
                content = at + 2;
            } else {
                int octets = first & 0x7F;
                if (octets == 0 || octets > 4) {
                    throw new IllegalArgumentException("longitud DER no admitida");
                }
                length = 0;
                for (int i = 0; i < octets; i++) {
                    length = (length << 8) | (der[at + 2 + i] & 0xFF);
                }
                content = at + 2 + octets;
            }
            if (length < 0 || content + length > der.length) {
                throw new IllegalArgumentException("DER truncado");
            }
            return new Tlv(tag, at, content, content + length);
        }
    }
}
