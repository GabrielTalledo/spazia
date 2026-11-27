package pe.edu.pucp.tesis.spazia.reporting.internal.exports;

import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import pe.edu.pucp.tesis.spazia.reporting.internal.indicators.Ranges;
import pe.edu.pucp.tesis.spazia.reporting.internal.indicators.ReportingAccess;
import pe.edu.pucp.tesis.spazia.shared.web.FieldIssue;

/**
 * Exportación CSV y Excel por espacio (FE-48, DLT-036): solo el personal del alcance; el rango es {@code [from, to)} con la misma
 * granularidad automática de las series; por encima de {@link ExportService#maxRows()} filas responde 422 con el máximo.
 */
@RestController
class ExportController {

    static final MediaType XLSX = MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
    static final MediaType CSV = MediaType.parseMediaType("text/csv;charset=UTF-8");
    private static final Duration DEFAULT_RANGE = Duration.ofDays(7);
    private static final Duration MAX_RANGE = Duration.ofDays(1830);
    private static final Map<String, ExportService.Dataset> DATASETS = Map.of("readings", ExportService.Dataset.READINGS,
            "occupancy", ExportService.Dataset.OCCUPANCY, "reservations", ExportService.Dataset.RESERVATIONS,
            "alerts", ExportService.Dataset.ALERTS, "indicators", ExportService.Dataset.INDICATORS);

    private final ReportingAccess access;
    private final ExportService service;
    private final Clock clock;

    ExportController(ReportingAccess access, ExportService service, Clock clock) {
        this.access = access;
        this.service = service;
        this.clock = clock;
    }

    @GetMapping("/api/v1/spaces/{space_id}/export")
    ResponseEntity<?> export(@PathVariable("space_id") UUID spaceId, @RequestParam(name = "dataset", required = false) String dataset,
                             @RequestParam(name = "format", required = false) String format,
                             @RequestParam(name = "from", required = false) String from,
                             @RequestParam(name = "to", required = false) String to,
                             @RequestParam(name = "granularity", required = false) String granularity,
                             HttpServletRequest request) throws IOException {
        Optional<ResponseEntity<?>> denied = access.checkSpace(spaceId, ReportingAccess.STAFF, request);
        if (denied.isPresent()) {
            return denied.get();
        }
        Ranges.Range range = Ranges.parse(from, to, clock.instant(), DEFAULT_RANGE, MAX_RANGE);
        List<FieldIssue> issues = new ArrayList<>(range.issues());
        ExportService.Dataset ds = dataset == null ? null : DATASETS.get(dataset);
        if (ds == null) {
            issues.add(new FieldIssue("dataset", "El conjunto debe ser readings, occupancy, reservations, alerts o indicators."));
        }
        if (!"csv".equals(format) && !"xlsx".equals(format)) {
            issues.add(new FieldIssue("format", "El formato debe ser csv o xlsx."));
        }
        Ranges.Granularity requested = Ranges.granularity(granularity, issues);
        if (!issues.isEmpty()) {
            return access.invalid(request, issues);
        }
        Ranges.Granularity g = Ranges.choose(range.from(), range.to(), requested);
        long rows = service.count(spaceId, ds, g, range.from(), range.to());
        if (rows > service.maxRows()) {
            return access.unprocessable(request, "La exportación tendría " + rows + " filas y el máximo es " + service.maxRows()
                    + ". Acorta el rango o usa una resolución más gruesa.", List.of(new FieldIssue("from", "Rango demasiado amplio.")));
        }
        ExportWriter.Table table = service.table(spaceId, ds, g, range.from(), range.to());
        boolean csv = "csv".equals(format);
        byte[] body = csv ? ExportWriter.csv(table) : ExportWriter.xlsx(table);
        String name = "spazia-" + dataset + "-" + g.wire() + "-" + range.from().toString().substring(0, 10) + "." + format;
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(name).build().toString())
                .contentType(csv ? CSV : XLSX).body(body);
    }
}
