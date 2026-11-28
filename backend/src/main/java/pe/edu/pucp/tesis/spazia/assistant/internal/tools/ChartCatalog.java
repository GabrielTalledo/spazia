package pe.edu.pucp.tesis.spazia.assistant.internal.tools;

import com.networknt.schema.Error;
import com.networknt.schema.Schema;
import com.networknt.schema.SchemaLocation;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.SpecificationVersion;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * Construye y valida el gráfico de {@code render_chart} (T-19, FE-110, SPEC-020 R1 y R2): catálogo de proyecciones
 * {@code assistant/charts/projections.v1.json} (tipos admitidos, eje, unidad y textos) y validación contra
 * {@code chart-spec.v1}. El título, las etiquetas y los nombres de las series salen del catálogo, nunca del modelo.
 */
@Component
public class ChartCatalog {

    private static final String SCHEMA_ID = "urn:spazia:schema:chart-spec:1";
    private static final int MAX_SERIES = 8;
    private static final int MAX_POINTS = 500;
    private static final int MAX_TOTAL_POINTS = 2000;

    /** Resultado guardado que se cita: identificador, herramienta de origen y datos completos. */
    public record Source(String resultId, String tool, Map<String, Object> data) {
    }

    /** Especificación válida o código de error de herramienta ({@code not_chartable}, {@code chart_type_not_supported}, …). */
    public record Built(Map<String, Object> spec, String error) {
    }

    private final Map<String, Map<String, Object>> tools;
    private final List<String> weekdays;
    private final Schema schema;
    private final JsonMapper mapper;

    @SuppressWarnings("unchecked")
    ChartCatalog(JsonMapper mapper) {
        this.mapper = mapper;
        try (InputStream catalog = new ClassPathResource("assistant/charts/projections.v1.json").getInputStream();
             InputStream source = new ClassPathResource("contract/schemas/chart-spec.v1.schema.json").getInputStream()) {
            Map<String, Object> raw = mapper.readValue(catalog, new TypeReference<>() {
            });
            tools = (Map<String, Map<String, Object>>) raw.get("tools");
            weekdays = (List<String>) raw.get("weekdays");
            String text = new String(source.readAllBytes(), StandardCharsets.UTF_8);
            schema = SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12, b -> b.schemas(Map.of(SCHEMA_ID, text)))
                    .getSchema(SchemaLocation.of(SCHEMA_ID));
            schema.initializeValidators();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Tipos de gráfico que admite la herramienta; vacío si no es graficable. */
    @SuppressWarnings("unchecked")
    public List<String> types(String tool) {
        return tools.containsKey(tool) ? (List<String>) tools.get(tool).get("types") : List.of();
    }

    /** Aplica, en este orden, {@code not_chartable}, {@code chart_type_not_supported} e {@code incompatible_results}. */
    public Built build(String chartType, List<Source> sources) {
        if (sources.stream().anyMatch(s -> !tools.containsKey(s.tool()))) {
            return new Built(null, "not_chartable");
        }
        if (sources.stream().anyMatch(s -> !types(s.tool()).contains(chartType))) {
            return new Built(null, "chart_type_not_supported");
        }
        Map<String, Object> first = tools.get(sources.getFirst().tool());
        String unit = unit(sources.getFirst());
        if (sources.stream().anyMatch(s -> !tools.get(s.tool()).get("x_kind").equals(first.get("x_kind")) || !unit(s).equals(unit))) {
            return new Built(null, "incompatible_results");
        }
        List<Map<String, Object>> series = new ArrayList<>();
        for (Source s : sources) {
            for (Charts.Series projected : Charts.project(s.tool(), chartType, s.data(), weekdays)) {
                if (!projected.points().isEmpty()) {
                    series.add(series(s, projected));
                }
            }
        }
        int total = series.stream().mapToInt(m -> ((List<?>) m.get("points")).size()).sum();
        if (series.isEmpty()) {
            return new Built(null, "not_chartable");
        }
        if (series.size() > MAX_SERIES || total > MAX_TOTAL_POINTS
                || series.stream().anyMatch(m -> ((List<?>) m.get("points")).size() > MAX_POINTS)) {
            return new Built(null, "incompatible_results");
        }
        Map<String, Object> spec = new LinkedHashMap<>();
        spec.put("version", "chart-spec.v1");
        spec.put("chart_type", chartType);
        spec.put("title", first.get("title"));
        spec.put("x_kind", first.get("x_kind"));
        spec.put("x_label", first.get("x_label"));
        spec.put("y_label", first.get("y_label"));
        spec.put("y_unit", unit);
        spec.put("series", series);
        spec.put("result_ids", sources.stream().map(Source::resultId).distinct().toList());
        List<Error> errors = schema.validate(mapper.valueToTree(spec));
        if (!errors.isEmpty()) {
            throw new IllegalStateException("El gráfico no cumple chart-spec.v1: " + errors.getFirst().getMessage());
        }
        return new Built(spec, null);
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> series(Source s, Charts.Series projected) {
        Map<String, String> names = (Map<String, String>) tools.get(s.tool()).get("series");
        String name = projected.name() != null ? projected.name() : names.get(projected.nameKey());
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("name", name.length() > 60 ? name.substring(0, 60) : name);
        out.put("result_id", s.resultId());
        out.put("points", projected.points());
        return out;
    }

    private String unit(Source s) {
        Object fixed = tools.get(s.tool()).get("unit");
        String unit = fixed instanceof String u ? u : Charts.unit(s.data());
        return unit.length() > 16 ? unit.substring(0, 16) : unit;
    }
}
