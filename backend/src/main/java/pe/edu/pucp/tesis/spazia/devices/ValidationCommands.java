package pe.edu.pucp.tesis.spazia.devices;

import java.util.UUID;

/** Orden de captura de validación del conteo (SPEC-024 §2.1 F); devuelve el identificador de la orden creada. */
public interface ValidationCommands {

    UUID sendValidationCapture(UUID nodeId, UUID sessionId, int durationS, int everyS);
}
