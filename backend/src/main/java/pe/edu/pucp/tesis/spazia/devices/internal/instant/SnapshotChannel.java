package pe.edu.pucp.tesis.spazia.devices.internal.instant;

import java.time.Duration;
import java.util.Optional;
import java.util.UUID;

/**
 * Canal efímero de la vista instantánea (ADR-0024, INV-06, INV-07): abre un cliente MQTT propio, se suscribe solo al tópico exacto
 * {@code tesis-spazia/{env}/v1/{node_id}/snapshots/{command_id}}, ejecuta la publicación de la orden, espera la respuesta hasta el
 * plazo y cierra siempre. La respuesta vive solo en memoria.
 */
public interface SnapshotChannel {

    Optional<Reply> exchange(UUID nodeId, UUID commandId, Duration timeout, Runnable publish);

    /** Respuesta del nodo: JPEG o, si {@code json}, el error {@code {v, command_id, error}} del contrato. */
    record Reply(byte[] body, boolean json) {
    }
}
