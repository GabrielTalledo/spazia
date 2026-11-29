package pe.edu.pucp.tesis.spazia.devices.internal.models;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Puerto de AWS IoT Jobs (SPEC-023 R6 a R8, R13): crear, cancelar y leer la ejecución de cada nodo. */
public interface JobsGateway {

    /** Estado de la ejecución de un nodo ({@code QUEUED} … {@code REMOVED}) y el código que informa el agente. */
    public record Execution(String status, Optional<String> code, Optional<String> detail) {
    }

    /** Crea un trabajo de tipo instantánea con URL prefirmada, aborto por proporción de fallas y plazo en curso. */
    void create(String jobId, List<UUID> nodeIds, String document);

    void cancel(String jobId);

    /**
     * Trabajo de un solo nodo sin artefacto ni URL prefirmada (rotación de certificado, {@code cert-rotation-job.v1}, ADR-0028); el
     * plazo en curso lo fija el adaptador.
     */
    void createPlain(String jobId, UUID nodeId, String document);

    /** Cancela la ejecución de un solo nodo (baja de FE-53) sin tocar las demás del trabajo. */
    void cancelExecution(String jobId, UUID nodeId);

    Optional<Execution> execution(String jobId, UUID nodeId);
}
