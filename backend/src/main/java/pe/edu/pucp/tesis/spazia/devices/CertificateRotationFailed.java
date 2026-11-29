package pe.edu.pucp.tesis.spazia.devices;

import java.util.UUID;

/** Evento: la rotación falló y el nodo sigue con el certificado anterior (SPEC-027 R6, INV-12); {@code code} es el failure_code. */
public record CertificateRotationFailed(UUID nodeId, UUID rotationId, String code) {
}
