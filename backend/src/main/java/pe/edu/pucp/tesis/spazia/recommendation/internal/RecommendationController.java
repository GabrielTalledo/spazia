package pe.edu.pucp.tesis.spazia.recommendation.internal;

import jakarta.servlet.http.HttpServletRequest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import pe.edu.pucp.tesis.spazia.recommendation.internal.RecommendationRules.Candidate;
import pe.edu.pucp.tesis.spazia.recommendation.internal.texts.TextTemplate;
import pe.edu.pucp.tesis.spazia.shared.SpaceAccessPolicy;
import pe.edu.pucp.tesis.spazia.shared.web.FieldIssue;
import pe.edu.pucp.tesis.spazia.shared.web.ProblemFactory;
import pe.edu.pucp.tesis.spazia.space.SpaceDirectory;
import pe.edu.pucp.tesis.spazia.space.SpaceWeather;
import pe.edu.pucp.tesis.spazia.space.SpaceWeatherQuery;
import pe.edu.pucp.tesis.spazia.telemetry.ReadingsView;
import tools.jackson.databind.JsonNode;

/**
 * Recomendaciones vigentes y sus textos editables (FE-72, RF-14). Con datos de más de 15 minutos no se recomienda sobre valores viejos:
 * se responde «sin datos recientes» (04 §4.7). Los textos por espacio los edita el personal y se aplican sin desplegar (FE-109):
 * al guardar solo se aceptan variables conocidas y al responder se sustituyen con {@link TextTemplate}. Con el pronóstico activo en un
 * espacio no cerrado se añade el aviso de lluvia probable (CAMBIO-019).
 */
@RestController
class RecommendationController {

    private static final Duration STALE = Duration.ofMinutes(15);
    private static final Set<String> ALL = Set.of("user", "operator", "admin");
    private static final Set<String> STAFF = Set.of("operator", "admin");

    private final SpaceAccessPolicy policy;
    private final ProblemFactory problems;
    private final ReadingsView readings;
    private final JdbcClient jdbc;
    private final Clock clock;
    private final SpaceWeatherQuery weather;
    private final SpaceDirectory spaces;

    RecommendationController(SpaceAccessPolicy policy, ProblemFactory problems, ReadingsView readings, JdbcClient jdbc, Clock clock,
                             SpaceWeatherQuery weather, SpaceDirectory spaces) {
        this.weather = weather;
        this.spaces = spaces;
        this.policy = policy;
        this.problems = problems;
        this.readings = readings;
        this.jdbc = jdbc;
        this.clock = clock;
    }

    private ResponseEntity<?> denied(UUID spaceId, Set<String> roles, HttpServletRequest request) {
        return switch (policy.check(spaceId, roles)) {
            case ALLOWED -> null;
            case NOT_VISIBLE -> problems.response(request, 404, null);
            case FORBIDDEN -> problems.response(request, 403, null);
        };
    }

    private Map<String, String> texts(UUID spaceId) {
        Map<String, String> m = new LinkedHashMap<>(RecommendationRules.DEFAULT_TEXTS);
        jdbc.sql("SELECT recommendation_code, text FROM recommendation_text WHERE space_id = ?").param(spaceId)
                .query((rs, n) -> Map.entry(rs.getString(1), rs.getString(2))).list().forEach(e -> m.put(e.getKey(), e.getValue()));
        return m;
    }

    @GetMapping("/api/v1/spaces/{space_id}/recommendations")
    ResponseEntity<?> current(@PathVariable("space_id") UUID spaceId, HttpServletRequest request) {
        ResponseEntity<?> no = denied(spaceId, ALL, request);
        if (no != null) {
            return no;
        }
        Instant now = clock.instant();
        var uv = readings.latest(spaceId, "uv_index").filter(l -> Duration.between(l.ts(), now).compareTo(STALE) <= 0);
        var temp = readings.latest(spaceId, "temperature").filter(l -> Duration.between(l.ts(), now).compareTo(STALE) <= 0);
        var hum = readings.latest(spaceId, "relative_humidity").filter(l -> Duration.between(l.ts(), now).compareTo(STALE) <= 0);
        Map<String, String> texts = texts(spaceId);
        List<Candidate> found = RecommendationRules.evaluate(uv.map(ReadingsView.Latest::value).orElse(null),
                temp.map(ReadingsView.Latest::value).orElse(null), hum.map(ReadingsView.Latest::value).orElse(null));
        Map<String, Double> values = new LinkedHashMap<>();
        values.put("iuv", uv.map(ReadingsView.Latest::value).orElse(null));
        values.put("temperatura", temp.map(ReadingsView.Latest::value).orElse(null));
        values.put("humedad", hum.map(ReadingsView.Latest::value).orElse(null));
        List<Map<String, Object>> out = new ArrayList<>();
        if (uv.isEmpty() && temp.isEmpty()) {
            out.add(item("no_recent_data", "info", texts, List.of(), values, now));
        }
        for (Candidate c : found) {
            out.add(item(c.code(), c.level(), texts, c.variables(), values, now));
        }
        rain(spaceId, now).ifPresent(out::add);
        return ResponseEntity.ok(out);
    }

    /** Lluvia probable según el pronóstico; vacío si está desactivado, no disponible o el espacio es cerrado. */
    private Optional<Map<String, Object>> rain(UUID spaceId, Instant now) {
        SpaceWeather forecast = weather.weather(spaceId);
        if (!forecast.available() || forecast.closedEnclosure() || forecast.rainAlert() == null) {
            return Optional.empty();
        }
        String hour = DateTimeFormatter.ofPattern("HH:mm").format(forecast.rainAlert().at().atZone(spaces.timezone(spaceId)));
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("code", "rain_expected");
        m.put("level", "caution");
        m.put("message", "Lluvia probable a las " + hour + ": considera otro horario o una zona techada.");
        m.put("variables", List.of());
        m.put("valid_until", now.plus(STALE).toString());
        return Optional.of(m);
    }

    private static Map<String, Object> item(String code, String level, Map<String, String> texts, List<String> vars,
                                            Map<String, Double> values, Instant now) {
        String message = TextTemplate.render(texts.get(code), values);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("code", code);
        m.put("level", level);
        m.put("message", message);
        m.put("variables", vars);
        m.put("valid_until", now.plus(STALE).toString());
        return m;
    }

    @GetMapping("/api/v1/spaces/{space_id}/recommendation-texts")
    ResponseEntity<?> listTexts(@PathVariable("space_id") UUID spaceId, HttpServletRequest request) {
        ResponseEntity<?> no = denied(spaceId, STAFF, request);
        return no != null ? no : ResponseEntity.ok(Map.of("items", stored(spaceId)));
    }

    private List<Map<String, Object>> stored(UUID spaceId) {
        return jdbc.sql("SELECT recommendation_code, text, updated_at FROM recommendation_text WHERE space_id = ? ORDER BY 1")
                .param(spaceId).query((rs, n) -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("recommendation_code", rs.getString(1));
                    m.put("text", rs.getString(2));
                    m.put("updated_at", rs.getObject(3, java.time.OffsetDateTime.class).toInstant().toString());
                    return m;
                }).list();
    }

    @PutMapping("/api/v1/spaces/{space_id}/recommendation-texts")
    ResponseEntity<?> setTexts(@PathVariable("space_id") UUID spaceId, @RequestBody JsonNode body, HttpServletRequest request) {
        ResponseEntity<?> no = denied(spaceId, STAFF, request);
        if (no != null) {
            return no;
        }
        List<FieldIssue> issues = new ArrayList<>();
        JsonNode items = body.path("items");
        if (!items.isArray()) {
            issues.add(new FieldIssue("items", "Envía la lista de textos."));
        } else {
            for (int i = 0; i < items.size(); i++) {
                String code = items.get(i).path("recommendation_code").asString("");
                String text = items.get(i).path("text").asString("");
                if (!RecommendationRules.DEFAULT_TEXTS.containsKey(code)) {
                    issues.add(new FieldIssue("items[" + i + "].recommendation_code", "Recomendación desconocida."));
                }
                if (text.isBlank() || text.length() > 280) {
                    issues.add(new FieldIssue("items[" + i + "].text", "Debe tener entre 1 y 280 caracteres."));
                }
                List<String> unknown = TextTemplate.unknownVariables(text);
                if (!unknown.isEmpty()) {
                    issues.add(new FieldIssue("items[" + i + "].text", "Variables no disponibles: {" + String.join("}, {", unknown)
                            + "}. Usa {iuv}, {temperatura} o {humedad}."));
                }
            }
        }
        if (!issues.isEmpty()) {
            return problems.response(request, 400, issues);
        }
        for (JsonNode it : items) {
            jdbc.sql("""
                    INSERT INTO recommendation_text (space_id, recommendation_code, text) VALUES (?, ?, ?)
                    ON CONFLICT (space_id, recommendation_code)
                    DO UPDATE SET text = EXCLUDED.text, version = recommendation_text.version + 1, updated_at = now()
                    """).param(spaceId).param(it.path("recommendation_code").asString()).param(it.path("text").asString()).update();
        }
        return ResponseEntity.ok(Map.of("items", stored(spaceId)));
    }
}
