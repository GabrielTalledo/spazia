package pe.edu.pucp.tesis.spazia.devices.internal;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.security.cert.CertificateException;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;

/** Vigencia del certificado emitido por el aprovisionador (ADR-0028): se lee del PEM público, nunca de material de clave. */
final class CertificateValidity {

    private CertificateValidity() {
    }

    static NodeProvisioner.Rotated of(String certificateId, String pem) {
        try {
            X509Certificate cert = (X509Certificate) CertificateFactory.getInstance("X.509")
                    .generateCertificate(new ByteArrayInputStream(pem.getBytes(StandardCharsets.US_ASCII)));
            return new NodeProvisioner.Rotated(certificateId, pem, cert.getNotBefore().toInstant(), cert.getNotAfter().toInstant());
        } catch (CertificateException e) {
            throw new IllegalStateException("El certificado emitido no se pudo leer.", e);
        }
    }
}
