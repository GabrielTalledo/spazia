package pe.edu.pucp.tesis.spazia.devices;

import java.util.Collection;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Lo que la validación del conteo (FE-69, occupancy) necesita saber de nodos, modelos y órdenes, sin leer las tablas de
 * {@code devices} (RNF-22).
 */
public interface ValidationNodes {

    /** El nodo tiene hoy una asignación vigente a ese espacio. */
    boolean isAssigned(UUID spaceId, UUID nodeId);

    Optional<UUID> modelVersionId(UUID nodeId);

    /** Etiqueta {@code nombre@versión} del modelo registrado. */
    Optional<String> modelLabel(UUID modelVersionId);

    /** De las órdenes dadas, las que terminaron sin resultado ({@code expired} o {@code failed}). */
    Set<UUID> endedWithoutResult(Collection<UUID> commandIds);
}
