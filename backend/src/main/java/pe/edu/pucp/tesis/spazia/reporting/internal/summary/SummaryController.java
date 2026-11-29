package pe.edu.pucp.tesis.spazia.reporting.internal.summary;

import jakarta.servlet.http.HttpServletRequest;
import java.time.Clock;
import java.time.Duration;
import java.util.Optional;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import pe.edu.pucp.tesis.spazia.reporting.internal.indicators.ReportingAccess;
import pe.edu.pucp.tesis.spazia.shared.web.ProblemFactory;

/** Resumen con IA de un reporte (FE-115): leer, generar, regenerar y publicar; operator y admin con alcance sobre el espacio. */
@RestController
class SummaryController {

    /** Cuerpo opcional ({@code ReportSummaryRequest}): {@code force} pide regenerar sin usar la caché. */
    record GenerateRequest(Boolean force) {
    }

    private final Clock clock;
    private final SummaryService service;
    private final ReportingAccess access;
    private final ProblemFactory problems;

    SummaryController(SummaryService service, ReportingAccess access, ProblemFactory problems, Clock clock) {
        this.clock = clock;
        this.service = service;
        this.access = access;
        this.problems = problems;
    }

    @GetMapping("/api/v1/spaces/{space_id}/reports/{report_id}/summary")
    ResponseEntity<?> get(@PathVariable("space_id") UUID spaceId, @PathVariable("report_id") UUID reportId, HttpServletRequest request) {
        Optional<ResponseEntity<?>> denied = access.checkSpace(spaceId, ReportingAccess.STAFF, request);
        if (denied.isPresent()) {
            return denied.get();
        }
        return service.get(spaceId, reportId).<ResponseEntity<?>>map(ResponseEntity::ok).orElseGet(() -> access.status(request, 404));
    }

    @GetMapping("/api/v1/spaces/{space_id}/reports/{report_id}/insights")
    ResponseEntity<?> insights(@PathVariable("space_id") UUID spaceId, @PathVariable("report_id") UUID reportId,
                               HttpServletRequest request) {
        Optional<ResponseEntity<?>> denied = access.checkSpace(spaceId, ReportingAccess.STAFF, request);
        if (denied.isPresent()) {
            return denied.get();
        }
        return respond(service.rules(spaceId, reportId), request);
    }

    @PostMapping("/api/v1/spaces/{space_id}/reports/{report_id}/summary")
    ResponseEntity<?> generate(@PathVariable("space_id") UUID spaceId, @PathVariable("report_id") UUID reportId,
                               @RequestBody(required = false) GenerateRequest body, HttpServletRequest request) {
        Optional<ResponseEntity<?>> denied = access.checkSpace(spaceId, ReportingAccess.STAFF, request);
        if (denied.isPresent()) {
            return denied.get();
        }
        boolean force = body != null && Boolean.TRUE.equals(body.force());
        return respond(service.generate(spaceId, reportId, access.caller().userId(), force), request);
    }

    @PostMapping("/api/v1/spaces/{space_id}/reports/{report_id}/summary/publish")
    ResponseEntity<?> publish(@PathVariable("space_id") UUID spaceId, @PathVariable("report_id") UUID reportId,
                              HttpServletRequest request) {
        Optional<ResponseEntity<?>> denied = access.checkSpace(spaceId, ReportingAccess.STAFF, request);
        if (denied.isPresent()) {
            return denied.get();
        }
        return respond(service.publish(spaceId, reportId, access.caller().userId()), request);
    }

    private ResponseEntity<?> respond(SummaryService.Outcome o, HttpServletRequest request) {
        if (o.status() == 200) {
            return ResponseEntity.ok(o.body());
        }
        if (o.code() == null) {
            return access.status(request, o.status());
        }
        ResponseEntity.BodyBuilder b = ResponseEntity.status(o.status());
        if (o.retryAfter() != null) {
            b.header("Retry-After", Long.toString(Math.max(1, Duration.between(clock.instant(), o.retryAfter()).toSeconds())));
        }
        return b.contentType(org.springframework.http.MediaType.APPLICATION_PROBLEM_JSON)
                .body(problems.build(request, o.status(), o.code(), null));
    }
}
