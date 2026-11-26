package pe.edu.pucp.tesis.spazia.space.internal;

import jakarta.servlet.http.HttpServletRequest;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import pe.edu.pucp.tesis.spazia.audit.AuditTrail;
import pe.edu.pucp.tesis.spazia.shared.web.FieldIssue;
import pe.edu.pucp.tesis.spazia.shared.web.ProblemFactory;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * FE-50 (SD-02, ADR-0012): rangos de color de las capas de ocupación, temperatura, humedad y UV. Sin rangos propios cada capa usa los de
 * referencia (OMS, NWS, 0,4 y 0,8); el operador cambia o restablece los de una capa con control de versión. Solo colorea el mapa.
 */
@RestController
class MapLayerController {

    private static final Set<String> READ = Set.of("user", "operator", "admin");
    private static final Set<String> STAFF = Set.of("operator", "admin");

    private final JdbcClient jdbc;
    private final JsonMapper json;
    private final SpaceStore spaces;
    private final SpaceCaller caller;
    private final ProblemFactory problems;
    private final AuditTrail audit;

    MapLayerController(JdbcClient jdbc, JsonMapper json, SpaceStore spaces, SpaceCaller caller, ProblemFactory problems,
                       AuditTrail audit) {
        this.jdbc = jdbc;
        this.json = json;
        this.spaces = spaces;
        this.caller = caller;
        this.problems = problems;
        this.audit = audit;
    }

    private record Custom(JsonNode bands, int version, Instant updatedAt) {
    }

    @GetMapping("/api/v1/spaces/{space_id}/map-layers")
    @Transactional(readOnly = true)
    ResponseEntity<?> list(@PathVariable("space_id") UUID spaceId, HttpServletRequest request) {
        Optional<ResponseEntity<?>> denied = caller.authorize(spaceId, READ, request);
        if (denied.isPresent()) {
            return denied.get();
        }
        List<Object> layers = new ArrayList<>();
        for (String layer : MapLayerDefaults.LAYERS) {
            layers.add(view(spaceId, layer));
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("space_id", spaceId);
        body.put("layers", layers);
        return ResponseEntity.ok(body);
    }

    @PutMapping("/api/v1/spaces/{space_id}/map-layers/{map_layer}")
    @Transactional
    ResponseEntity<?> set(@PathVariable("space_id") UUID spaceId, @PathVariable("map_layer") String layer, @RequestBody JsonNode body,
                          HttpServletRequest request) {
        Optional<ResponseEntity<?>> denied = caller.authorize(spaceId, STAFF, request);
        if (denied.isPresent()) {
            return denied.get();
        }
        if (!MapLayerDefaults.LAYERS.contains(layer)) {
            return problems.response(request, 404, null);
        }
        List<MapLayerDefaults.Band> bands = parse(body);
        if (bands == null) {
            return problems.response(request, 400, List.of(new FieldIssue("body",
                    "Envía los tramos (bands, cada uno con from, to y level) y la versión que viste (expected_version).")));
        }
        String invalid = MapLayerDefaults.invalid(bands);
        if (invalid != null) {
            return problems.response(request, 422, List.of(new FieldIssue("bands", invalid)));
        }
        int expected = body.get("expected_version").asInt();
        String bandsJson = json.writeValueAsString(bands.stream().map(MapLayerDefaults::asMap).toList());
        int rows = expected == 0
                ? jdbc.sql("""
                        INSERT INTO space_map_layer (space_id, layer, bands, version, updated_by)
                        VALUES (?, ?, ?::jsonb, 1, ?) ON CONFLICT DO NOTHING
                        """).param(spaceId).param(layer).param(bandsJson).param(caller.userId()).update()
                : jdbc.sql("""
                        UPDATE space_map_layer SET bands = ?::jsonb, version = version + 1, updated_by = ?, updated_at = now()
                        WHERE space_id = ? AND layer = ? AND version = ?
                        """).param(bandsJson).param(caller.userId()).param(spaceId).param(layer).param(expected).update();
        if (rows != 1) {
            return problems.response(request, 409, List.of(new FieldIssue("expected_version",
                    "Los rangos cambiaron mientras los editabas; recarga y vuelve a intentar.")));
        }
        audit.user("map_layer.set", "space_map_layer", spaceId, spaceId, caller.userId(), new HashMap<>(Map.of("layer", layer)));
        return ResponseEntity.ok(view(spaceId, layer));
    }

    @DeleteMapping("/api/v1/spaces/{space_id}/map-layers/{map_layer}")
    @Transactional
    ResponseEntity<?> reset(@PathVariable("space_id") UUID spaceId, @PathVariable("map_layer") String layer,
                            HttpServletRequest request) {
        Optional<ResponseEntity<?>> denied = caller.authorize(spaceId, STAFF, request);
        if (denied.isPresent()) {
            return denied.get();
        }
        if (!MapLayerDefaults.LAYERS.contains(layer)) {
            return problems.response(request, 404, null);
        }
        if (jdbc.sql("DELETE FROM space_map_layer WHERE space_id = ? AND layer = ?").param(spaceId).param(layer).update() > 0) {
            audit.user("map_layer.reset", "space_map_layer", spaceId, spaceId, caller.userId(), new HashMap<>(Map.of("layer", layer)));
        }
        return ResponseEntity.noContent().build();
    }

    private Map<String, Object> view(UUID spaceId, String layer) {
        SpaceStore.Row space = spaces.find(spaceId).orElseThrow();
        MapLayerDefaults.Layer ref = MapLayerDefaults.of(layer, space.occupancyLow(), space.occupancyHigh());
        Optional<Custom> custom = jdbc.sql("SELECT bands::text, version, updated_at FROM space_map_layer WHERE space_id = ? AND layer = ?")
                .param(spaceId).param(layer)
                .query((rs, i) -> new Custom(json.readTree(rs.getString(1)), rs.getInt(2), rs.getTimestamp(3).toInstant())).optional();
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("layer", layer);
        m.put("unit", ref.unit());
        m.put("bands", custom.isPresent() ? custom.get().bands() : ref.bands().stream().map(MapLayerDefaults::asMap).toList());
        m.put("source", custom.isPresent() ? "custom" : "default");
        m.put("reference", custom.isPresent() ? null : ref.reference());
        m.put("version", custom.map(Custom::version).orElse(0));
        m.put("updated_at", custom.map(Custom::updatedAt).orElse(null));
        return m;
    }

    /** Lee {@code MapLayerWrite}; nulo si el cuerpo no tiene la forma del contrato. */
    private static List<MapLayerDefaults.Band> parse(JsonNode body) {
        if (body == null || !body.isObject() || !body.path("expected_version").isInt() || body.get("expected_version").asInt() < 0
                || !body.path("bands").isArray()) {
            return null;
        }
        List<MapLayerDefaults.Band> bands = new ArrayList<>();
        for (JsonNode b : body.get("bands")) {
            boolean fromOk = !b.has("from") || b.get("from").isNumber();
            boolean toOk = !b.has("to") || b.get("to").isNumber();
            if (!b.isObject() || !fromOk || !toOk || !b.path("level").isString()) {
                return null;
            }
            bands.add(new MapLayerDefaults.Band(b.has("from") ? b.get("from").asDouble() : null,
                    b.has("to") ? b.get("to").asDouble() : null, b.get("level").asString()));
        }
        return bands;
    }
}
