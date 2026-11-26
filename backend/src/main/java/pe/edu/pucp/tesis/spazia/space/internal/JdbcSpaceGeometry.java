package pe.edu.pucp.tesis.spazia.space.internal;

import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Component;
import pe.edu.pucp.tesis.spazia.space.SpaceGeometry;

/** Distancia de un punto al polígono vigente del espacio (FE-104, DLT-035), leído de {@code space.boundary_geojson}. */
@Component
class JdbcSpaceGeometry implements SpaceGeometry {

    private final SpaceStore store;

    JdbcSpaceGeometry(SpaceStore store) {
        this.store = store;
    }

    @Override
    public Optional<Double> distanceToBoundaryMeters(UUID spaceId, double lat, double lon) {
        return store.find(spaceId).map(SpaceStore.Row::boundary).map(Polygons::parse).filter(Polygons.Parsed::ok)
                .map(p -> Polygons.distanceMeters(p.vertices(), lat, lon));
    }
}
