package pe.edu.pucp.tesis.spazia.reporting.internal.daily;

import jakarta.servlet.http.HttpServletRequest;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import pe.edu.pucp.tesis.spazia.reporting.internal.indicators.ReportingAccess;
import pe.edu.pucp.tesis.spazia.scheduling.ScheduledTaskHandler;
import pe.edu.pucp.tesis.spazia.scheduling.TaskType;
import pe.edu.pucp.tesis.spazia.shared.web.FieldIssue;

/** Consulta del parte diario para operador asignado y administrador, y su tarea programada (SPEC-021 R13). */
@RestController
class DailyOpsEndpoints implements ScheduledTaskHandler {

    private final JdbcClient jdbc;
    private final ReportingAccess access;
    private final DailyOpsService service;

    DailyOpsEndpoints(JdbcClient jdbc, ReportingAccess access, DailyOpsService service) {
        this.jdbc = jdbc;
        this.access = access;
        this.service = service;
    }

    @Override
    public TaskType type() {
        return TaskType.DAILY_OPS_REPORT;
    }

    @Override
    public void run(TaskContext context) {
        service.generate(context.scheduledFor().atZone(context.timezone()).toLocalDate());
    }

    @GetMapping("/api/v1/spaces/{space_id}/daily-ops-reports")
    ResponseEntity<?> list(@PathVariable("space_id") UUID space,
                           @RequestParam(name = "from", required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                           @RequestParam(name = "to", required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                           HttpServletRequest request) {
        Optional<ResponseEntity<?>> denied = access.checkSpace(space, ReportingAccess.STAFF, request);
        if (denied.isPresent()) {
            return denied.get();
        }
        LocalDate end = to != null ? to : LocalDate.now(java.time.ZoneId.of("America/Lima"));
        LocalDate start = from != null ? from : end.minusDays(30);
        if (start.isAfter(end) || ChronoUnit.DAYS.between(start, end) > 31) {
            return access.invalid(request, List.of(new FieldIssue("from", "Elige un periodo de hasta 31 días.")));
        }
        return ResponseEntity.ok(Map.of("items", jdbc.sql("SELECT report_date, status, narrative_status, generated_at "
                        + "FROM daily_ops_report WHERE space_id = ? AND report_date BETWEEN ? AND ? ORDER BY report_date DESC")
                .params(space, start, end)
                .query((rs, i) -> summary(rs.getObject(1, LocalDate.class), rs.getString(2), rs.getString(3),
                        rs.getObject(4, OffsetDateTime.class)))
                .list()));
    }

    @GetMapping("/api/v1/spaces/{space_id}/daily-ops-reports/{report_date}")
    ResponseEntity<?> detail(@PathVariable("space_id") UUID space,
                             @PathVariable("report_date") @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
                             HttpServletRequest request) {
        Optional<ResponseEntity<?>> denied = access.checkSpace(space, ReportingAccess.STAFF, request);
        if (denied.isPresent()) {
            return denied.get();
        }
        Optional<Map<String, Object>> found = jdbc.sql("""
                        SELECT d.report_date, d.status, d.narrative_status, d.generated_at, d.sections::text, d.narrative::text, s.name
                          FROM daily_ops_report d JOIN space s ON s.space_id = d.space_id
                         WHERE d.space_id = ? AND d.report_date = ?
                        """)
                .params(space, date)
                .query((rs, i) -> {
                    Map<String, Object> m = summary(rs.getObject(1, LocalDate.class), rs.getString(2), rs.getString(3),
                            rs.getObject(4, OffsetDateTime.class));
                    m.put("space_id", space);
                    m.put("space_name", rs.getString(7));
                    m.put("sections", service.sections(rs.getString(5)));
                    m.putAll(service.narrativeView(rs.getString(6)));
                    return m;
                }).optional();
        return found.<ResponseEntity<?>>map(ResponseEntity::ok).orElseGet(() -> access.status(request, 404));
    }

    private static Map<String, Object> summary(LocalDate date, String status, String narrative, OffsetDateTime generated) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("report_date", date.toString());
        m.put("status", status);
        m.put("narrative_status", narrative);
        m.put("generated_at", generated.toInstant().toString());
        return m;
    }
}
