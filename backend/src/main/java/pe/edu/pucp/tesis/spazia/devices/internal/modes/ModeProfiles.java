package pe.edu.pucp.tesis.spazia.devices.internal.modes;

import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import pe.edu.pucp.tesis.spazia.audit.AuditTrail;
import pe.edu.pucp.tesis.spazia.devices.internal.fleet.FleetError;
import tools.jackson.databind.JsonNode;

/**
 * Perfiles de modo del nodo (FE-59, SPEC-027 R14 y R15, D-06): intervalos de lectura, latido y captura y plantilla de pantalla de
 * {@code normal}, {@code event} y {@code maintenance}. La edición usa versión esperada para no pisar el cambio de otro {@code admin}.
 */
@Component
class ModeProfiles {

    static final Set<String> MODES = Set.of("normal", "event", "maintenance");
    private static final Set<String> TEMPLATES = Set.of("standard", "event", "maintenance");

    record Profile(String mode, int readingIntervalS, int heartbeatIntervalS, Integer captureIntervalS, String displayTemplate,
                   int version) {

        Map<String, Object> view() {
            Map<String, Object> v = new LinkedHashMap<>();
            v.put("mode", mode);
            v.put("reading_interval_s", readingIntervalS);
            v.put("heartbeat_interval_s", heartbeatIntervalS);
            v.put("capture_interval_s", captureIntervalS);
            v.put("display_template", displayTemplate);
            v.put("version", version);
            return v;
        }
    }

    private final JdbcClient jdbc;
    private final AuditTrail audit;
    private final Clock clock;

    ModeProfiles(JdbcClient jdbc, AuditTrail audit, Clock clock) {
        this.jdbc = jdbc;
        this.audit = audit;
        this.clock = clock;
    }

    List<Profile> list() {
        return jdbc.sql(SELECT + " ORDER BY CASE mode WHEN 'normal' THEN 1 WHEN 'event' THEN 2 ELSE 3 END")
                .query((rs, n) -> map(rs)).list();
    }

    Optional<Profile> find(String mode) {
        return jdbc.sql(SELECT + " WHERE mode = ?").param(mode).query((rs, n) -> map(rs)).optional();
    }

    /** {@code updateNodeModeProfile}: 409 {@code version_conflict} si {@code expected_version} no es la guardada. */
    @Transactional
    Profile update(String mode, JsonNode body, UUID actor) {
        if (!MODES.contains(mode)) {
            throw FleetError.notFound();
        }
        int reading = range(body, "reading_interval_s", 10, 3600);
        int heartbeat = range(body, "heartbeat_interval_s", 30, 600);
        JsonNode captureNode = body.path("capture_interval_s");
        if (captureNode.isMissingNode()) {
            throw FleetError.invalid("capture_interval_s", "Indica el intervalo de captura o déjalo vacío para pausar la visión.");
        }
        Integer capture = captureNode.isNull() ? null : range(body, "capture_interval_s", 10, 3600);
        String template = body.path("display_template").asString("");
        if (!TEMPLATES.contains(template)) {
            throw FleetError.invalid("display_template", "Elige una plantilla de pantalla válida.");
        }
        JsonNode expected = body.path("expected_version");
        if (!expected.isInt() || expected.asInt() < 1) {
            throw FleetError.invalid("expected_version", "Indica la versión que estás editando.");
        }
        int updated = jdbc.sql("""
                UPDATE node_mode_profile SET reading_interval_s = :r, heartbeat_interval_s = :h, capture_interval_s = :c,
                       display_template = :t, updated_by = :u, updated_at = :at, version = version + 1
                WHERE mode = :mode AND version = :expected
                """).param("r", reading).param("h", heartbeat).param("c", capture, java.sql.Types.INTEGER).param("t", template)
                .param("u", actor).param("at", clock.instant().atOffset(java.time.ZoneOffset.UTC)).param("mode", mode)
                .param("expected", expected.asInt()).update();
        if (updated == 0) {
            throw FleetError.conflict("version_conflict");
        }
        Profile profile = find(mode).orElseThrow();
        Map<String, Object> detail = new LinkedHashMap<>(profile.view());
        audit.user("node_mode_profile.update", "node_mode_profile", null, null, actor, detail);
        return profile;
    }

    private static int range(JsonNode body, String field, int min, int max) {
        JsonNode value = body.path(field);
        if (!value.isInt() || value.asInt() < min || value.asInt() > max) {
            throw FleetError.invalid(field, "El valor debe estar entre " + min + " y " + max + " segundos.");
        }
        return value.asInt();
    }

    private static final String SELECT = """
            SELECT mode, reading_interval_s, heartbeat_interval_s, capture_interval_s, display_template, version FROM node_mode_profile
            """;

    private static Profile map(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new Profile(rs.getString("mode"), rs.getInt("reading_interval_s"), rs.getInt("heartbeat_interval_s"),
                rs.getObject("capture_interval_s", Integer.class), rs.getString("display_template"), rs.getInt("version"));
    }
}
