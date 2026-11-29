package pe.edu.pucp.tesis.spazia.devices;

import java.util.UUID;

/** Evento: un nodo entró o salió de cuarentena (CP-39, INV-15, SPEC-027 R17); {@code actor} es {@code system} o el id del admin. */
public record NodeQuarantineChanged(UUID nodeId, boolean entered, String actor) {
}
