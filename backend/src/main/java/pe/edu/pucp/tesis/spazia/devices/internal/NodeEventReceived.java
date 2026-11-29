package pe.edu.pucp.tesis.spazia.devices.internal;

import java.time.Instant;
import java.util.UUID;
import tools.jackson.databind.JsonNode;

/**
 * Evento interno del módulo: llegó por primera vez un {@code event.v1} del nodo que otra parte de devices debe atender en la misma
 * transacción ({@code certificate_rotated}, ADR-0028; {@code mode_changed}, SPEC-027 R15). No sale del módulo.
 */
public record NodeEventReceived(UUID nodeId, String code, JsonNode detail, Instant receivedAt) {
}
