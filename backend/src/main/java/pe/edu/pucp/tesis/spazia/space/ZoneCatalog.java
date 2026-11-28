package pe.edu.pucp.tesis.spazia.space;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Catálogo versionado de zonas de un espacio (SPEC-024 §2.1 F); devices lo usa para fijar {@code zones_version}. */
public interface ZoneCatalog {

    Optional<Integer> currentZonesVersion(UUID spaceId);

    List<ZoneView> zones(UUID spaceId, int version);

    record ZoneView(UUID zoneId, String name, int version, List<int[]> polygonPx, boolean active) {
    }
}
