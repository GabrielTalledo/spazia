package pe.edu.pucp.tesis.spazia.reporting.internal.alarms;

import jakarta.servlet.http.HttpServletRequest;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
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
import pe.edu.pucp.tesis.spazia.reporting.internal.indicators.Ranges;
import pe.edu.pucp.tesis.spazia.reporting.internal.indicators.ReportingAccess;
import pe.edu.pucp.tesis.spazia.space.SpaceDirectory;

/**
 * Ruta {@code getAlarmPerformance} (CAMBIO-019, RF-15; alimenta IND-19 a IND-21): lectura de las alertas del espacio para el
 * operador y el administrador (INV-05). Solo consulta; las cifras se calculan al pedirlas y no se guardan.
 */
@RestController
class AlarmPerformanceController {

    private static final Duration DEFAULT_PERIOD = Duration.ofDays(7);
    private static final Duration MAX_PERIOD = Duration.ofDays(92);

    private final ReportingAccess access;
    private final SpaceDirectory spaces;
    private final JdbcClient jdbc;
    private final Clock clock;

    AlarmPerformanceController(ReportingAccess access, SpaceDirectory spaces, JdbcClient jdbc, Clock clock) {
        this.access = access;
        this.spaces = spaces;
        this.jdbc = jdbc;
        this.clock = clock;
    }

    @GetMapping("/api/v1/spaces/{space_id}/alarm-performance")
    ResponseEntity<?> performance(@PathVariable("space_id") UUID spaceId, @RequestParam(name = "from", required = false) String from,
                                  @RequestParam(name = "to", required = false) String to, HttpServletRequest request) {
        Optional<ResponseEntity<?>> denied = access.checkSpace(spaceId, ReportingAccess.STAFF, request);
        if (denied.isPresent()) {
            return denied.get();
        }
        Instant now = clock.instant();
        Ranges.Range range = Ranges.parse(from, to, now, DEFAULT_PERIOD, MAX_PERIOD);
        if (!range.valid()) {
            return access.invalid(request, range.issues());
        }
        // El futuro no tiene alertas y diluiría la tasa: el período termina, como tarde, ahora.
        Instant end = range.to().isAfter(now) ? now : range.to();
        Instant start = range.from().isAfter(end) ? end : range.from();
        AlarmStats.Result result = AlarmStats.compute(alarms(spaceId, start, end), start, end, spaces.timezone(spaceId));
        return ResponseEntity.ok(view(start, end, result));
    }

    /** Alertas abiertas en el período más las anteriores que seguían abiertas a su fin. */
    private List<AlarmStats.Alarm> alarms(UUID spaceId, Instant from, Instant to) {
        return jdbc.sql("""
                        SELECT a.alert_id, a.opened_at, a.acknowledged_at, a.closed_at, r.alert_rule_id, r.source, v.code, r.operator,
                               r.threshold_low::numeric, r.threshold_high::numeric, r.severity
                        FROM alert a
                        JOIN alert_rule r ON r.space_id = a.space_id AND r.alert_rule_id = a.alert_rule_id
                        LEFT JOIN variable_catalog v ON v.variable_id = r.variable_id
                        WHERE a.space_id = ? AND a.opened_at < ? AND (a.opened_at >= ? OR a.closed_at IS NULL OR a.closed_at >= ?)
                        """)
                .param(spaceId).param(Timestamp.from(to)).param(Timestamp.from(from)).param(Timestamp.from(to))
                .query((rs, i) -> new AlarmStats.Alarm(rs.getObject(1, UUID.class),
                        new AlarmStats.Rule(rs.getObject(5, UUID.class), rs.getString(6), rs.getString(7), rs.getString(8),
                                rs.getBigDecimal(9), rs.getBigDecimal(10), rs.getString(11)),
                        instant(rs, 2), instant(rs, 3), instant(rs, 4)))
                .list();
    }

    private static Instant instant(ResultSet rs, int column) throws SQLException {
        Timestamp value = rs.getTimestamp(column);
        return value == null ? null : value.toInstant();
    }

    private static Map<String, Object> view(Instant from, Instant to, AlarmStats.Result r) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("from", from.toString());
        m.put("to", to.toString());
        m.put("total", r.total());
        m.put("alarms_per_hour", r.alarmsPerHour());
        m.put("mean_seconds_to_ack", r.meanSecondsToAck());
        m.put("mean_seconds_to_close", r.meanSecondsToClose());
        m.put("acknowledged_count", r.acknowledgedCount());
        m.put("closed_count", r.closedCount());
        m.put("standing_count", r.standingCount());
        m.put("standing_threshold_hours", AlarmStats.STANDING_AFTER.toHours());
        m.put("chattering_count", r.chatteringCount());
        m.put("daily", r.daily().stream().map(d -> Map.of("date", d.date().toString(), "count", d.count())).toList());
        m.put("top_rules", r.topRules().stream().map(t -> Map.of("rule", rule(t.rule()), "count", t.count())).toList());
        m.put("chattering", r.chattering().stream()
                .map(c -> Map.of("rule", rule(c.rule()), "count", c.count(), "window_start", c.windowStart().toString())).toList());
        m.put("standing", r.standing().stream()
                .map(s -> Map.of("alert_id", s.alertId(), "rule", rule(s.rule()), "opened_at", s.openedAt().toString())).toList());
        return m;
    }

    private static Map<String, Object> rule(AlarmStats.Rule rule) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("alert_rule_id", rule.ruleId());
        m.put("source", rule.source());
        m.put("variable", rule.variable());
        m.put("operator", rule.operator());
        m.put("threshold_low", rule.thresholdLow());
        m.put("threshold_high", rule.thresholdHigh());
        m.put("severity", rule.severity());
        return m;
    }
}
