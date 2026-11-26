package pe.edu.pucp.tesis.spazia.space.internal;

import jakarta.servlet.http.HttpServletRequest;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import pe.edu.pucp.tesis.spazia.audit.AuditTrail;
import pe.edu.pucp.tesis.spazia.shared.web.FieldIssue;
import pe.edu.pucp.tesis.spazia.shared.web.ProblemFactory;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * FE-50 (SD-02): zonas de conteo del espacio en píxeles de la imagen de la cámara. Una zona no se edita: cada cambio crea una
 * versión nueva con otro {@code zone_id} y deja inactivas las anteriores, para que los conteos pasados conserven su geometría.
 */
@RestController
class ZoneController {

    private static final Set<String> STAFF = Set.of("operator", "admin");
    private static final int MAX_VERTICES = 64;

    private final JdbcClient jdbc;
    private final JsonMapper json;
    private final SpaceCaller caller;
    private final ProblemFactory problems;
    private final AuditTrail audit;

    ZoneController(JdbcClient jdbc, JsonMapper json, SpaceCaller caller, ProblemFactory problems, AuditTrail audit) {
        this.jdbc = jdbc;
        this.json = json;
        this.caller = caller;
        this.problems = problems;
        this.audit = audit;
    }

    @GetMapping("/api/v1/spaces/{space_id}/zones")
    @Transactional(readOnly = true)
    ResponseEntity<?> list(@PathVariable("space_id") UUID spaceId, HttpServletRequest request) {
        Optional<ResponseEntity<?>> denied = caller.authorize(spaceId, STAFF, request);
        if (denied.isPresent()) {
            return denied.get();
        }
        return ResponseEntity.ok(jdbc.sql("""
                SELECT zone_id, name, version, polygon_px::text, active FROM zone
                WHERE space_id = ? AND active ORDER BY name, version
                """).param(spaceId).query((rs, i) -> view(rs.getObject(1, UUID.class), rs.getString(2), rs.getInt(3),
                json.readTree(rs.getString(4)), rs.getBoolean(5))).list());
    }

    @PostMapping("/api/v1/spaces/{space_id}/zones")
    @Transactional
    ResponseEntity<?> createVersion(@PathVariable("space_id") UUID spaceId, @RequestBody JsonNode body, HttpServletRequest request) {
        Optional<ResponseEntity<?>> denied = caller.authorize(spaceId, STAFF, request);
        if (denied.isPresent()) {
            return denied.get();
        }
        List<FieldIssue> issues = validate(body);
        if (!issues.isEmpty()) {
            return problems.response(request, 400, issues);
        }
        String name = body.get("name").asString().strip();
        jdbc.sql("SELECT pg_advisory_xact_lock(hashtextextended(?, 0))").param(spaceId + "/" + name).query().listOfRows();
        int next = jdbc.sql("SELECT COALESCE(max(version), 0) + 1 FROM zone WHERE space_id = ? AND name = ?")
                .param(spaceId).param(name).query(Integer.class).single();
        if (body.path("version").isInt() && body.get("version").asInt() != next) {
            return problems.response(request, 409, List.of(new FieldIssue("version",
                    "La zona ya tiene una versión más reciente; recarga y vuelve a intentar.")));
        }
        UUID zoneId = UUID.randomUUID();
        jdbc.sql("UPDATE zone SET active = false WHERE space_id = ? AND name = ? AND active").param(spaceId).param(name).update();
        jdbc.sql("INSERT INTO zone (zone_id, space_id, name, version, polygon_px, active) VALUES (?, ?, ?, ?, ?::jsonb, true)")
                .param(zoneId).param(spaceId).param(name).param(next).param(body.get("polygon_px").toString()).update();
        audit.user("zone.version", "zone", zoneId, spaceId, caller.userId(), Map.of("name", name, "version", next));
        return ResponseEntity.status(201).body(view(zoneId, name, next, body.get("polygon_px"), true));
    }

    private static List<FieldIssue> validate(JsonNode b) {
        if (b == null || !b.isObject()) {
            return List.of(new FieldIssue("body", "El cuerpo debe ser un objeto."));
        }
        if (!b.path("name").isString() || b.get("name").asString().strip().isEmpty() || b.get("name").asString().length() > 80) {
            return List.of(new FieldIssue("name", "El nombre de la zona debe tener entre 1 y 80 caracteres."));
        }
        JsonNode poly = b.get("polygon_px");
        if (poly == null || !poly.isArray() || poly.size() < 3 || poly.size() > MAX_VERTICES) {
            return List.of(new FieldIssue("polygon_px", "La zona necesita entre 3 y " + MAX_VERTICES + " vértices."));
        }
        for (JsonNode p : poly) {
            if (!p.isArray() || p.size() != 2 || !p.get(0).isInt() || !p.get(1).isInt() || p.get(0).asInt() < 0 || p.get(1).asInt() < 0) {
                return List.of(new FieldIssue("polygon_px", "Cada vértice debe ser un par [x, y] de píxeles enteros no negativos."));
            }
        }
        return List.of();
    }

    private static Map<String, Object> view(UUID id, String name, int version, JsonNode polygon, boolean active) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("zone_id", id);
        m.put("name", name);
        m.put("version", version);
        m.put("polygon_px", polygon);
        m.put("active", active);
        return m;
    }
}
