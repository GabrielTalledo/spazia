package pe.edu.pucp.tesis.spazia.devices;

import java.time.Instant;
import java.util.UUID;

/** Evento: una persona consumió la mitad de su cuota de vistas instantáneas en la ventana {@code window} (SPEC-024 §2.1 F). */
public record SnapshotQuotaHalfReached(UUID userId, UUID spaceId, String window, Instant at) {
}
