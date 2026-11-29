package pe.edu.pucp.tesis.spazia.reporting.internal.forecast;

import jakarta.servlet.http.HttpServletRequest;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import pe.edu.pucp.tesis.spazia.occupancy.PublicOccupancySeries;
import pe.edu.pucp.tesis.spazia.reporting.internal.indicators.ReportingAccess;
import pe.edu.pucp.tesis.spazia.shared.web.FieldIssue;
import pe.edu.pucp.tesis.spazia.space.EnabledVariable;
import pe.edu.pucp.tesis.spazia.space.SpaceDirectory;

/**
 * Ruta {@code getSpaceForecast} (SPEC-028 R4 y R5, FE-77): perfil histórico de aforo e IUV de la fecha pedida (por defecto mañana, hasta
 * dentro de 7 días), siempre rotulado como referencial.
 */
@RestController
class ForecastController {

    static final String LABEL = "Referencial, no confiable";
    private static final int MAX_AHEAD_DAYS = 7;

    private final ReportingAccess access;
    private final PublicOccupancySeries occupancy;
    private final SpaceDirectory spaces;
    private final JdbcClient jdbc;
    private final Clock clock;

    ForecastController(ReportingAccess access, PublicOccupancySeries occupancy, SpaceDirectory spaces, JdbcClient jdbc, Clock clock) {
        this.access = access;
        this.occupancy = occupancy;
        this.spaces = spaces;
        this.jdbc = jdbc;
        this.clock = clock;
    }

    @GetMapping("/api/v1/spaces/{space_id}/forecast")
    ResponseEntity<?> forecast(@PathVariable("space_id") UUID spaceId, @RequestParam(name = "date", required = false) String date,
                               HttpServletRequest request) {
        Optional<ResponseEntity<?>> denied = access.checkSpace(spaceId, ReportingAccess.STAFF, request);
        if (denied.isPresent()) {
            return denied.get();
        }
        ZoneId zone = spaces.timezone(spaceId);
        LocalDate today = LocalDate.ofInstant(clock.instant(), zone);
        LocalDate wanted;
        try {
            wanted = date == null ? today.plusDays(1) : LocalDate.parse(date);
        } catch (DateTimeParseException e) {
            return access.invalid(request, List.of(new FieldIssue("date", "Usa una fecha con el formato AAAA-MM-DD.")));
        }
        if (wanted.isAfter(today.plusDays(MAX_AHEAD_DAYS))) {
            return access.invalid(request, List.of(new FieldIssue("date", "El pronóstico llega hasta dentro de 7 días.")));
        }
        Forecasting.Result result = build(spaceId, wanted, today, zone);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("space_id", spaceId);
        body.put("date", wanted.toString());
        body.put("available", result.available());
        body.put("label", LABEL);
        body.put("days_with_data", result.daysWithData());
        body.put("weekday_samples", result.weekdaySamples());
        body.put("reason", result.available() ? null : "insufficient_history");
        body.put("points", result.points().stream().map(ForecastController::point).toList());
        return ResponseEntity.ok(body);
    }

    /** La ventana termina antes de hoy: el día en curso está incompleto y las fechas futuras no tienen datos. */
    private Forecasting.Result build(UUID spaceId, LocalDate date, LocalDate today, ZoneId zone) {
        LocalDate anchor = date.isBefore(today) ? date : today;
        Instant from = anchor.minusDays(Forecasting.WINDOW_DAYS).atStartOfDay(zone).toInstant();
        Instant to = anchor.atStartOfDay(zone).toInstant();
        List<Forecasting.Sample> people = occupancy.hourly(spaceId, from, to).stream().filter(p -> p.mean() != null)
                .map(p -> new Forecasting.Sample(p.hour(), p.mean())).toList();
        Forecasting.Levels levels = spaces.profile(spaceId)
                .map(p -> new Forecasting.Levels(p.capacity(), p.occupancyLow(), p.occupancyHigh()))
                .orElse(new Forecasting.Levels(0, 0, 0));
        return Forecasting.build(date, zone, people, uv(spaceId, from, to), levels);
    }

    private List<Forecasting.Sample> uv(UUID spaceId, Instant from, Instant to) {
        EnabledVariable variable = spaces.enabledVariables(spaceId).get("uv_index");
        if (variable == null) {
            return List.of();
        }
        // Máximo horario, el mismo agregado que el IUV medido de la comparación (SPEC-028 R6); ver la decisión en Forecasting.
        return jdbc.sql("SELECT hour, max FROM reading_hour WHERE space_id = ? AND variable_id = ? AND hour >= ? AND hour < ? AND n > 0")
                .param(spaceId).param(variable.variableId()).param(from.atOffset(ZoneOffset.UTC)).param(to.atOffset(ZoneOffset.UTC))
                .query((rs, i) -> new Forecasting.Sample(rs.getObject("hour", OffsetDateTime.class).toInstant(), rs.getDouble("max")))
                .list();
    }

    private static Map<String, Object> point(Forecasting.Point p) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("hour", p.hour());
        m.put("occupancy", p.occupancy());
        m.put("occupancy_level", p.level());
        m.put("uv_index", p.uvIndex());
        return m;
    }
}
