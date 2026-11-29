package pe.edu.pucp.tesis.spazia.reporting.internal.uvi;

import jakarta.servlet.http.HttpServletRequest;
import java.time.Clock;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import pe.edu.pucp.tesis.spazia.reporting.internal.indicators.ReportingAccess;
import pe.edu.pucp.tesis.spazia.shared.web.FieldIssue;
import pe.edu.pucp.tesis.spazia.space.EnabledVariable;
import pe.edu.pucp.tesis.spazia.space.SpaceDirectory;

/**
 * Ruta {@code getUviComparison} (SPEC-028 R6 y R7, FE-49): IUV medido (máximo de cada hora) frente al pronóstico externo. Sin fuente
 * la respuesta es 200 con la serie medida sola y sin ningún aviso de falla.
 */
@RestController
class UviComparisonController {

    private final ReportingAccess access;
    private final UviForecasts forecasts;
    private final SpaceDirectory spaces;
    private final JdbcClient jdbc;
    private final Clock clock;

    UviComparisonController(ReportingAccess access, UviForecasts forecasts, SpaceDirectory spaces, JdbcClient jdbc, Clock clock) {
        this.access = access;
        this.forecasts = forecasts;
        this.spaces = spaces;
        this.jdbc = jdbc;
        this.clock = clock;
    }

    @GetMapping("/api/v1/spaces/{space_id}/uvi-comparison")
    ResponseEntity<?> compare(@PathVariable("space_id") UUID spaceId, @RequestParam(name = "date", required = false) String date,
                              HttpServletRequest request) {
        Optional<ResponseEntity<?>> denied = access.checkSpace(spaceId, ReportingAccess.STAFF, request);
        if (denied.isPresent()) {
            return denied.get();
        }
        ZoneId zone = spaces.timezone(spaceId);
        LocalDate today = LocalDate.ofInstant(clock.instant(), zone);
        LocalDate wanted;
        try {
            wanted = date == null ? today : LocalDate.parse(date);
        } catch (DateTimeParseException e) {
            return access.invalid(request, List.of(new FieldIssue("date", "Usa una fecha con el formato AAAA-MM-DD.")));
        }
        if (wanted.isAfter(today.plusDays(1))) {
            return access.invalid(request, List.of(new FieldIssue("date", "La comparación llega hasta mañana.")));
        }
        Map<Integer, Double> measured = measured(spaceId, wanted, zone);
        UviForecasts.Forecast external = forecasts.find(spaceId, wanted, zone).orElse(null);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("space_id", spaceId);
        body.put("date", wanted.toString());
        body.put("official_available", external != null && "official".equals(external.kind()));
        body.put("source", external == null ? null
                : Map.of("name", external.name(), "kind", external.kind(), "fetched_at", external.fetchedAt().toString()));
        body.put("hours", hours(measured, external == null ? Map.of() : external.hours()));
        return ResponseEntity.ok(body);
    }

    /** Máximo medido por hora local; sin datos, la hora no aparece (INV-03). */
    private Map<Integer, Double> measured(UUID spaceId, LocalDate date, ZoneId zone) {
        Map<Integer, Double> out = new TreeMap<>();
        EnabledVariable variable = spaces.enabledVariables(spaceId).get("uv_index");
        if (variable == null) {
            return out;
        }
        jdbc.sql("SELECT hour, max FROM reading_hour WHERE space_id = ? AND variable_id = ? AND hour >= ? AND hour < ? AND n > 0")
                .param(spaceId).param(variable.variableId())
                .param(date.atStartOfDay(zone).toInstant().atOffset(ZoneOffset.UTC))
                .param(date.plusDays(1).atStartOfDay(zone).toInstant().atOffset(ZoneOffset.UTC))
                .query(rs -> {
                    int hour = rs.getObject("hour", OffsetDateTime.class).toInstant().atZone(zone).getHour();
                    out.merge(hour, round(rs.getDouble("max")), Math::max);
                });
        return out;
    }

    private static List<Map<String, Object>> hours(Map<Integer, Double> measured, Map<Integer, Double> forecast) {
        TreeSet<Integer> all = new TreeSet<>(measured.keySet());
        all.addAll(forecast.keySet());
        return all.stream().map(h -> {
            Double m = measured.get(h);
            Double f = forecast.get(h);
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("hour", h);
            row.put("measured", m);
            row.put("forecast", f);
            row.put("difference", m == null || f == null ? null : round(m - f));
            return row;
        }).toList();
    }

    private static double round(double value) {
        return Math.round(value * 10) / 10.0;
    }
}
