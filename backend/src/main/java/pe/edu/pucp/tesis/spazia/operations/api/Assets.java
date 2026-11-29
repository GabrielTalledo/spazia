package pe.edu.pucp.tesis.spazia.operations.api;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Inventario de activos del espacio (SPEC-030 §2.2, FE-26) en solo lectura: el tablero valida con él el activo de una tarea y otros
 * módulos lo listan. Toda consulta lleva el espacio, así un activo ajeno no existe para quien llama (INV-05).
 */
public interface Assets {

    /** Activos del espacio que no están retirados, por nombre. */
    List<AssetView> listActive(UUID spaceId);

    /** Activo del espacio, si existe en él. */
    Optional<AssetRef> find(UUID spaceId, UUID assetId);

    /** Verdadero si el activo es del espacio y no está retirado (R2, R4). */
    boolean usable(UUID spaceId, UUID assetId);

    /** Vista mínima de un activo. */
    record AssetView(UUID assetId, UUID spaceId, String name, String kind, String status) {
    }

    /** Referencia para validar y mostrar el activo de una tarea. */
    record AssetRef(UUID assetId, UUID spaceId, String name, String status) {
    }
}
