package pe.edu.pucp.tesis.spazia.devices;

import java.util.Optional;
import java.util.UUID;

/** Traduce el {@code nombre@versión} que informa el nodo a la fila de {@code model_version} (FE-56, data-model §3.2). */
public interface ModelCatalog {

    /** Vacío si el texto es nulo, no tiene la forma {@code nombre@x.y.z} o el modelo no está registrado. */
    Optional<UUID> modelVersionId(String nameAtVersion);
}
