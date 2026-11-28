package pe.edu.pucp.tesis.spazia.devices.internal.models;

import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/** Creación de trabajos con su documento; una falla del servicio se informa como 503 sin detalles internos. */
@Component
class RolloutJobs {

    private static final Logger LOG = LoggerFactory.getLogger(RolloutJobs.class);

    private final JobsGateway gateway;
    private final JobDocuments documents;

    RolloutJobs(JobsGateway gateway, JobDocuments documents) {
        this.gateway = gateway;
        this.documents = documents;
    }

    void create(String jobId, String operation, int stage, ReleaseStore.Release release, List<UUID> nodes) {
        String document = documents.document(operation, stage, release);
        try {
            gateway.create(jobId, nodes, document);
        } catch (RuntimeException e) {
            LOG.error("No se pudo crear el trabajo job_id={}", jobId, e);
            throw new ModelError(503, null, null);
        }
    }
}
