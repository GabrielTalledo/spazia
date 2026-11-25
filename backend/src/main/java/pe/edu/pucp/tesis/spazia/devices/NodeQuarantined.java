package pe.edu.pucp.tesis.spazia.devices;

import java.time.Instant;
import java.util.UUID;

/**
 * Evento: un nodo superó la tasa permitida (INV-15, SPEC-006 R46). {@code state} es {@code quarantined} o {@code cut}; {@code at} es
 * el {@code received_at} del mensaje que lo provocó. Lo consumen las alertas (F2) y la consola de dispositivos.
 */
public record NodeQuarantined(UUID nodeId, String state, Instant at) {
}
