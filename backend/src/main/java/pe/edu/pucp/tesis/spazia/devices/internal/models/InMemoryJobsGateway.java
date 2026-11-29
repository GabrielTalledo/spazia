package pe.edu.pucp.tesis.spazia.devices.internal.models;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/** Doble en memoria de IoT Jobs: guarda los trabajos creados y permite fijar el estado de cada ejecución (pruebas y desarrollo). */
class InMemoryJobsGateway implements JobsGateway {

    record Job(String jobId, List<UUID> nodeIds, String document) {
    }

    private final Map<String, Job> jobs = new ConcurrentHashMap<>();
    private final Map<String, Execution> executions = new ConcurrentHashMap<>();
    private final List<String> cancelled = new CopyOnWriteArrayList<>();

    @Override
    public void create(String jobId, List<UUID> nodeIds, String document) {
        jobs.put(jobId, new Job(jobId, List.copyOf(nodeIds), document));
        nodeIds.forEach(n -> executions.put(jobId + n, new Execution("QUEUED", Optional.empty(), Optional.empty())));
    }

    @Override
    public void createPlain(String jobId, UUID nodeId, String document) {
        create(jobId, List.of(nodeId), document);
    }

    @Override
    public void cancel(String jobId) {
        cancelled.add(jobId);
    }

    @Override
    public void cancelExecution(String jobId, UUID nodeId) {
        executions.put(jobId + nodeId, new Execution("CANCELED", Optional.empty(), Optional.empty()));
    }

    @Override
    public Optional<Execution> execution(String jobId, UUID nodeId) {
        return Optional.ofNullable(executions.get(jobId + nodeId));
    }

    Optional<Job> job(String jobId) {
        return Optional.ofNullable(jobs.get(jobId));
    }

    List<String> cancelled() {
        return List.copyOf(cancelled);
    }

    void report(String jobId, UUID nodeId, String status, String code) {
        executions.put(jobId + nodeId, new Execution(status, Optional.ofNullable(code), Optional.empty()));
    }
}
