package pe.edu.pucp.tesis.spazia.devices.internal.models;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Puerto de AWS IoT Jobs (SPEC-023 R6 a R8, R13): crear, cancelar y leer la ejecución de cada nodo. */
interface JobsGateway {

    /** Estado de la ejecución de un nodo ({@code QUEUED} … {@code REMOVED}) y el código que informa el agente. */
    record Execution(String status, Optional<String> code, Optional<String> detail) {
    }

    /** Crea un trabajo de tipo instantánea con URL prefirmada, aborto por proporción de fallas y plazo en curso. */
    void create(String jobId, List<UUID> nodeIds, String document);

    void cancel(String jobId);

    Optional<Execution> execution(String jobId, UUID nodeId);
}
