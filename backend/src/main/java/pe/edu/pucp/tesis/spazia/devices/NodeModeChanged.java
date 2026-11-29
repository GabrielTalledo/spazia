package pe.edu.pucp.tesis.spazia.devices;

import java.util.UUID;

/** Evento: cambió el modo deseado del nodo (FE-59, SPEC-027 R14); {@code source} es {@code space} o {@code node}. */
public record NodeModeChanged(UUID nodeId, String mode, String source) {
}
