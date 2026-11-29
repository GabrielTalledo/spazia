package pe.edu.pucp.tesis.spazia.space.internal;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import pe.edu.pucp.tesis.spazia.space.PublicSpaceQuery;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Ficha pública del espacio (SPEC-022 R4) sobre la tabla {@code space}, propia de este módulo. */
@Component
class JdbcPublicSpaceQuery implements PublicSpaceQuery {

    private static final String SELECT = "SELECT space_id, name, kind, timezone, boundary_geojson::text, capacity FROM space";

    private final JdbcClient jdbc;
    private final JsonMapper json;

    JdbcPublicSpaceQuery(JdbcClient jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    @Override
    public List<PublicSpaceCard> activeSpaces(Collection<UUID> scope, UUID after, int limit) {
        return jdbc.sql(SELECT + " WHERE space_id = ANY(?) AND status = 'active' AND (?::uuid IS NULL OR space_id > ?::uuid)"
                        + " ORDER BY space_id LIMIT ?")
                .param(scope.toArray(UUID[]::new)).param(after).param(after).param(limit).query(this::map).list();
    }

    @Override
    public Optional<PublicSpaceCard> card(UUID spaceId) {
        return jdbc.sql(SELECT + " WHERE space_id = ?").param(spaceId).query(this::map).optional();
    }

    @Override
    public boolean isActive(UUID spaceId) {
        return jdbc.sql("SELECT status FROM space WHERE space_id = ?").param(spaceId).query(String.class).optional()
                .map("active"::equals).orElse(false);
    }

    @Override
    public Set<UUID> assignable(Collection<UUID> spaceIds) {
        return new LinkedHashSet<>(jdbc.sql("SELECT space_id FROM space WHERE space_id = ANY(?) AND status <> 'archived'")
                .param(spaceIds.toArray(UUID[]::new)).query(UUID.class).list());
    }

    @Override
    public List<UUID> publicDataSpaces(Collection<UUID> scope) {
        return jdbc.sql("SELECT space_id FROM space WHERE space_id = ANY(?) AND status = 'active' AND public_data_enabled"
                        + " ORDER BY space_id")
                .param(scope.toArray(UUID[]::new)).query(UUID.class).list();
    }

    @Override
    public List<CatalogVariable> variableCatalog() {
        return jdbc.sql("SELECT code, unit FROM variable_catalog ORDER BY code")
                .query((rs, i) -> new CatalogVariable(rs.getString(1), rs.getString(2))).list();
    }

    private PublicSpaceCard map(ResultSet rs, int i) throws SQLException {
        double[] c = centroid(rs.getString(5));
        return new PublicSpaceCard(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3), rs.getString(4),
                c == null ? null : c[1], c == null ? null : c[0], rs.getInt(6));
    }

    /** Promedio de los vértices del anillo exterior del polígono (lon, lat); nulo si el espacio no tiene contorno. */
    private double[] centroid(String geojson) {
        if (geojson == null) {
            return null;
        }
        JsonNode node = json.readTree(geojson);
        JsonNode geometry = node.has("geometry") ? node.get("geometry") : node;
        JsonNode ring = geometry.path("coordinates").path(0);
        if (!ring.isArray() || ring.isEmpty()) {
            return null;
        }
        double lon = 0;
        double lat = 0;
        for (JsonNode p : ring) {
            lon += p.path(0).asDouble();
            lat += p.path(1).asDouble();
        }
        return new double[] {lon / ring.size(), lat / ring.size()};
    }
}
