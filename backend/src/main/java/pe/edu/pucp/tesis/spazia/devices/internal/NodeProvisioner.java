package pe.edu.pucp.tesis.spazia.devices.internal;

import java.util.UUID;

/**
 * Puerto del aprovisionamiento del alta guiada (FE-52, ADR-0014): firma el certificado a partir de la CSR y vincula la política del
 * nodo, en dos pasos para que {@code node_onboarding} registre cada uno sin saltos. La clave privada nunca llega: solo la CSR.
 * El rol del núcleo no puede crear ni vincular en IoT (RNF-12); por eso el adaptador real vive fuera del núcleo.
 */
interface NodeProvisioner {

    /** Certificado emitido: identificador (64 hexadecimales) y contenido PEM, que solo se devuelve en la respuesta del alta. */
    record Issued(String certificateId, String certificatePem) {
    }

    /** Registra el Thing {@code thing_name = node_id} y emite el certificado desde la CSR; lanza si algo falla. */
    Issued issue(UUID nodeId, String csrPem);

    /** Vincula el certificado con el Thing y con la política del nodo ({@code tesis-spazia-<entorno>-node}); lanza si falla. */
    void attachPolicy(UUID nodeId, String certificateId);
}
