package pe.edu.pucp.tesis.spazia.operations.api;

import java.util.List;
import java.util.UUID;

/**
 * Inventario de activos del espacio (SPEC-030, FE-25) en solo lectura para otros módulos (reporting y assistant).
 */
public interface Assets {

    /** Activos del espacio que no están retirados, por nombre. */
    List<AssetView> listActive(UUID spaceId);

    /** Vista mínima de un activo. */
    record AssetView(UUID assetId, UUID spaceId, String name, String kind, String status) {
    }
}
