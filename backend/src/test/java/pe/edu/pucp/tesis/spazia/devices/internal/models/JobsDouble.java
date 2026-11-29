package pe.edu.pucp.tesis.spazia.devices.internal.models;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Acceso de pruebas al doble de IoT Jobs desde otros paquetes del módulo (rotación, flota): fija ejecuciones y lee lo creado. */
public final class JobsDouble {

    private JobsDouble() {
    }

    /** Fija el estado de la ejecución de un nodo como lo informaría IoT Jobs. */
    public static void report(JobsGateway gateway, String jobId, UUID nodeId, String status, String code) {
        ((InMemoryJobsGateway) gateway).report(jobId, nodeId, status, code);
    }

    /** Documento del trabajo creado, si existe. */
    public static Optional<String> document(JobsGateway gateway, String jobId) {
        return ((InMemoryJobsGateway) gateway).job(jobId).map(InMemoryJobsGateway.Job::document);
    }

    /** Nodos destino del trabajo creado. */
    public static List<UUID> targets(JobsGateway gateway, String jobId) {
        return ((InMemoryJobsGateway) gateway).job(jobId).map(InMemoryJobsGateway.Job::nodeIds).orElse(List.of());
    }

    /** Trabajos cancelados, en orden. */
    public static List<String> cancelled(JobsGateway gateway) {
        return ((InMemoryJobsGateway) gateway).cancelled();
    }
}
