package pe.edu.pucp.tesis.spazia.devices.internal.certs;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/** Puerto del certificado vigente de un nodo según el proveedor (SPEC-023 R16); vacío si no lo hay y rige lo ya registrado. */
interface CertificateExpiryReader {

    /** Identificador (64 hexadecimales) y vigencia del certificado que mantiene conectado al nodo. */
    record Current(String certificateId, Instant notBefore, Instant notAfter) {
    }

    Optional<Current> current(UUID nodeId);
}
