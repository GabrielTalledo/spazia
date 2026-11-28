package pe.edu.pucp.tesis.spazia.reporting.internal.reports;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import pe.edu.pucp.tesis.spazia.reporting.internal.goals.GoalService;
import pe.edu.pucp.tesis.spazia.reporting.internal.indicators.IndicatorCatalog;
import pe.edu.pucp.tesis.spazia.reporting.internal.indicators.IndicatorService;
import pe.edu.pucp.tesis.spazia.space.SpaceDirectory;

/**
 * Contenido de un reporte por secciones elegibles (FE-73, RF-16): cada sección agrupa indicadores del catálogo IND resumidos en el
 * periodo con la operación del catálogo, y el resumen compara las metas con su semáforo (FE-86). Un valor ausente es nulo y se
 * muestra «sin dato», nunca cero (INV-03).
 */
@Component
public class ReportContent {

    /** Secciones en el orden del reporte con su título y los indicadores que agrupan (adenda 1.6.0 de SPEC-002). */
    static final Map<String, String> TITLES = new LinkedHashMap<>();
    static final Map<String, List<String>> CODES = new LinkedHashMap<>();

    static {
        section("summary", "Resumen y metas", List.of());
        section("environment", "Condiciones ambientales", range(1, 5));
        section("occupancy", "Ocupación", range(6, 12));
        section("booking", "Reservas", range(13, 18));
        section("alerts", "Alertas", range(19, 21));
        section("data_quality", "Calidad de los datos", range(22, 26));
    }

    static final List<String> HEADERS = List.of("Indicador", "Valor del periodo", "Unidad", "Días con dato");
    static final List<String> GOAL_HEADERS = List.of("Indicador", "Valor del periodo", "Unidad", "Estado de la meta");

    /** Sección lista para dibujar: título, encabezados y filas (texto, número o nulo). */
    public record Section(String key, String title, List<String> headers, List<Object[]> rows) {
    }

    /** Documento completo: nombre del espacio, periodo y secciones. */
    public record Document(String spaceName, LocalDate from, LocalDate to, String kind, List<Section> sections,
                           List<String> summary) {

        public Document(String spaceName, LocalDate from, LocalDate to, String kind, List<Section> sections) {
            this(spaceName, from, to, kind, sections, List.of());
        }

        /** El mismo documento con el resumen publicado como primera sección (SPEC-020 R7). */
        public Document withSummary(List<String> paragraphs) {
            return new Document(spaceName, from, to, kind, sections, paragraphs);
        }
    }

    private final IndicatorService indicators;
    private final GoalService goals;
    private final SpaceDirectory spaces;
    private final JdbcClient jdbc;

    ReportContent(IndicatorService indicators, GoalService goals, SpaceDirectory spaces, JdbcClient jdbc) {
        this.indicators = indicators;
        this.goals = goals;
        this.spaces = spaces;
        this.jdbc = jdbc;
    }

    public Document build(ReportStore.Report r) {
        ZoneId zone = spaces.timezone(r.spaceId());
        Instant from = r.periodStart().atStartOfDay(zone).toInstant();
        Instant to = r.periodEnd().plusDays(1).atStartOfDay(zone).toInstant();
        String name = jdbc.sql("SELECT name FROM space WHERE space_id = :s").param("s", r.spaceId()).query(String.class).single();
        List<Section> out = new ArrayList<>();
        for (String key : TITLES.keySet()) {
            if (r.sections().contains(key)) {
                out.add("summary".equals(key) ? summary(r.spaceId(), from, to) : indicators(key, r.spaceId(), from, to));
            }
        }
        return new Document(name, r.periodStart(), r.periodEnd(), r.kind(), out);
    }

    private Section indicators(String key, UUID space, Instant from, Instant to) {
        List<Object[]> rows = new ArrayList<>();
        for (String code : CODES.get(key)) {
            IndicatorCatalog.Definition d = IndicatorCatalog.find(code).orElseThrow();
            if (!d.available()) {
                rows.add(new Object[] {d.name(), null, d.unit(), null});
                continue;
            }
            if (d.kind() != IndicatorCatalog.Kind.DAILY) {
                continue;
            }
            List<IndicatorService.DayValue> days = indicators.daily(space, from, to, List.of(code));
            long withData = days.stream().filter(v -> v.value() != null).count();
            rows.add(new Object[] {d.name(), IndicatorService.summarize(d.rangeOp(), days), d.unit(), withData + " de " + days.size()});
        }
        return new Section(key, TITLES.get(key), HEADERS, rows);
    }

    private Section summary(UUID space, Instant from, Instant to) {
        List<Object[]> rows = new ArrayList<>();
        for (GoalService.Status s : goals.list(space)) {
            GoalService.Goal g = s.goal();
            IndicatorCatalog.Definition d = IndicatorCatalog.find(g.code()).orElseThrow();
            Double value = IndicatorService.summarize(d.rangeOp(), indicators.daily(space, from, to, List.of(g.code())));
            rows.add(new Object[] {d.name(), value, d.unit(), light(GoalService.light(g.direction(), g.warn(), g.alert(), value))});
        }
        return new Section("summary", TITLES.get("summary"), GOAL_HEADERS, rows);
    }

    private static String light(String code) {
        return switch (code) {
            case "green" -> "En meta";
            case "amber" -> "En aviso";
            case "red" -> "Fuera de meta";
            default -> "Sin dato";
        };
    }

    private static void section(String key, String title, List<String> codes) {
        TITLES.put(key, title);
        CODES.put(key, codes);
    }

    private static List<String> range(int first, int last) {
        List<String> codes = new ArrayList<>();
        for (int i = first; i <= last; i++) {
            codes.add("IND-%02d".formatted(i));
        }
        return codes;
    }
}
