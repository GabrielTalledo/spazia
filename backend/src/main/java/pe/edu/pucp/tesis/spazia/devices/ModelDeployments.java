package pe.edu.pucp.tesis.spazia.devices;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Modelo activo por nodo y por espacio (SPEC-023 §2.1 F); lo consumen occupancy y las consultas del asistente. */
public interface ModelDeployments {

    Optional<ActiveModel> activeModel(UUID nodeId);

    List<ActiveModel> activeModelsInSpace(UUID spaceId);

    record ActiveModel(UUID nodeId, UUID modelVersionId, String name, String version, Instant activatedAt) {
    }
}
