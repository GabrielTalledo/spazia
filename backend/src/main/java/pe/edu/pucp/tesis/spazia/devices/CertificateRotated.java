package pe.edu.pucp.tesis.spazia.devices;

import java.util.UUID;

/** Evento: el nodo conectó con el certificado nuevo y el anterior quedó revocado (FE-54, SPEC-027 R5, ADR-0028). */
public record CertificateRotated(UUID nodeId, String oldCertificateId, String newCertificateId) {
}
