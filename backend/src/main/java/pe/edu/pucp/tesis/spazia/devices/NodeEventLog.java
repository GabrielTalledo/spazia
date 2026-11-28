package pe.edu.pucp.tesis.spazia.devices;

import java.time.Instant;
import java.util.UUID;

/**
 * Puerta de escritura de {@code node_event} para sucesos que detecta otro módulo (FE-70, RNF-22): solo {@code devices} escribe su
 * tabla. Se une a la transacción del llamador, que es obligatoria, para que el suceso y su causa se confirmen juntos.
 */
public interface NodeEventLog {

    /** Registra la señal {@code drift_suspected} del nodo con su detalle JSON. */
    void driftSuspected(UUID nodeId, String payloadJson, Instant at);
}
