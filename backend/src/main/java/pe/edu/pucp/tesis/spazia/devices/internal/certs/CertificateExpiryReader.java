package pe.edu.pucp.tesis.spazia.devices.internal.certs;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/** Puerto del vencimiento del certificado de un nodo (SPEC-023 R16); vacío si no hay proveedor y rige lo ya registrado. */
interface CertificateExpiryReader {

    Optional<Instant> notAfter(UUID nodeId);
}
