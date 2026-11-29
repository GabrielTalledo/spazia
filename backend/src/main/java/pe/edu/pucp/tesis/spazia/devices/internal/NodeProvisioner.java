package pe.edu.pucp.tesis.spazia.devices.internal;

import java.util.UUID;

/**
 * Puerto del aprovisionamiento del alta guiada (FE-52, ADR-0014): firma el certificado a partir de la CSR y vincula la política del
 * nodo, en dos pasos para que {@code node_onboarding} registre cada uno sin saltos. La clave privada nunca llega: solo la CSR.
 * El rol del núcleo no puede crear ni vincular en IoT (RNF-12); por eso el adaptador real vive fuera del núcleo.
 */
public interface NodeProvisioner {

    /** Certificado emitido: identificador (64 hexadecimales) y contenido PEM, que solo se devuelve en la respuesta del alta. */
    public record Issued(String certificateId, String certificatePem) {
    }

    /** Registra el Thing {@code thing_name = node_id} y emite el certificado desde la CSR; lanza si algo falla. */
    Issued issue(UUID nodeId, String csrPem);

    /** Vincula el certificado con el Thing y con la política del nodo ({@code tesis-spazia-<entorno>-node}); lanza si falla. */
    void attachPolicy(UUID nodeId, String certificateId);

    /** Certificado de una rotación con su vigencia, leída del PEM emitido (ADR-0028 paso 3). */
    record Rotated(String certificateId, String certificatePem, java.time.Instant notBefore, java.time.Instant notAfter) {
    }

    /** Vigencia del certificado emitido, leída de su PEM; lanza {@link IllegalStateException} si no se puede leer. */
    default Rotated describe(Issued issued) {
        return CertificateValidity.of(issued.certificateId(), issued.certificatePem());
    }

    /** Acción {@code rotate_issue}: firma la CSR de la rotación ({@code CreateCertificateFromCsr}) y la adjunta; lanza si falla. */
    Rotated rotateIssue(UUID nodeId, String csrPem);

    /** Acción {@code detach}: separa política y principal del certificado de la cosa (baja y rotación); lanza si falla. */
    void detach(UUID nodeId, String certificateId);
}
