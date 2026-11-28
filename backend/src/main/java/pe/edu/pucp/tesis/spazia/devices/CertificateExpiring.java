package pe.edu.pucp.tesis.spazia.devices;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/** Evento: el certificado de un nodo vence pronto (SPEC-023 §2.3); notification avisa a los 30, 7 y 1 días. */
public record CertificateExpiring(UUID nodeId, Optional<UUID> spaceId, Instant notAfter, int thresholdDays) {
}
