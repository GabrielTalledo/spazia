package pe.edu.pucp.tesis.spazia.devices;

import java.util.UUID;

/** Estado del conteo por visión de un nodo (SPEC-024 §2.1 F); lo consulta occupancy antes de validar. */
public interface CountingStatus {

    boolean isOperational(UUID nodeId);
}
