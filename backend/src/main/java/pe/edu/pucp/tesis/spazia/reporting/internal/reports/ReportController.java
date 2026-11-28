package pe.edu.pucp.tesis.spazia.reporting.internal.reports;

import jakarta.servlet.http.HttpServletRequest;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import pe.edu.pucp.tesis.spazia.reporting.internal.indicators.ReportingAccess;
import pe.edu.pucp.tesis.spazia.shared.AuditRequested;
import pe.edu.pucp.tesis.spazia.shared.Cursor;
import pe.edu.pucp.tesis.spazia.shared.web.FieldIssue;
import tools.jackson.databind.JsonNode;

/**
 * Rutas de reportes de un espacio (FE-73, F-05; operator y admin, DLT-037): listado con cursor, pedido a pedido (202, lo genera el
 * trabajador) y descarga, que firma una URL de vida corta solo para quien tiene sesión y alcance (409 si aún no está listo).
 */
@RestController
class ReportController {

    static final Set<String> KINDS = Set.of("daily", "weekly", "monthly", "custom", "bulletin");
    static final int MAX_DAYS = 366;

    private final ReportStore store;
    private final ReportService service;
    private final ReportingAccess access;
    private final ApplicationEventPublisher events;

    ReportController(ReportStore store, ReportService service, ReportingAccess access, ApplicationEventPublisher events) {
        this.store = store;
        this.service = service;
        this.access = access;
        this.events = events;
    }

    @GetMapping("/api/v1/spaces/{space_id}/reports")
    ResponseEntity<?> list(@PathVariable("space_id") UUID spaceId, @RequestParam(name = "cursor", required = false) String cursor,
                           @RequestParam(name = "limit", defaultValue = "50") int limit, HttpServletRequest request) {
        Optional<ResponseEntity<?>> denied = access.checkSpace(spaceId, ReportingAccess.STAFF, request);
        if (denied.isPresent()) {
            return denied.get();
        }
        if (limit < 1 || limit > 100) {
            return access.invalid(request, List.of(new FieldIssue("limit", "Usa un tamaño de página entre 1 y 100.")));
        }
        Cursor c;
        try {
            c = cursor == null ? null : Cursor.decode(cursor);
        } catch (IllegalArgumentException e) {
            return access.invalid(request, List.of(new FieldIssue("cursor", "El cursor no es válido.")));
        }
        List<ReportStore.Report> rows = store.page(spaceId, c == null ? null : c.ts(), c == null ? null : c.id(), limit + 1);
        boolean more = rows.size() > limit;
        List<ReportStore.Report> items = more ? rows.subList(0, limit) : rows;
        Map<String, Object> body = new LinkedHashMap<>();
        Map<UUID, String> summaries = store.summaryStatuses(items.stream().map(ReportStore.Report::id).toList());
        body.put("items", items.stream().map(r -> view(r, summaries.getOrDefault(r.id(), "none"))).toList());
        ReportStore.Report last = more ? items.get(items.size() - 1) : null;
        body.put("next_cursor", last == null ? null : new Cursor(last.createdAt(), last.id()).encode());
        return ResponseEntity.ok(body);
    }

    @PostMapping("/api/v1/spaces/{space_id}/reports")
    ResponseEntity<?> request(@PathVariable("space_id") UUID spaceId, @RequestBody JsonNode b, HttpServletRequest request) {
        Optional<ResponseEntity<?>> denied = access.checkSpace(spaceId, ReportingAccess.STAFF, request);
        if (denied.isPresent()) {
            return denied.get();
        }
        List<FieldIssue> issues = new ArrayList<>();
        String kind = text(b, "kind");
        if (!KINDS.contains(kind)) {
            issues.add(new FieldIssue("kind", "Elige diario, semanal, mensual, personalizado o boletín."));
        }
        String format = text(b, "format");
        if (!ReportTaskHandlers.FORMATS.contains(format)) {
            issues.add(new FieldIssue("format", "Elige PDF, Excel o CSV."));
        }
        LocalDate from = date(b, "period_start", issues);
        LocalDate to = date(b, "period_end", issues);
        if (from != null && to != null && (from.isAfter(to) || ChronoUnit.DAYS.between(from, to) >= MAX_DAYS)) {
            issues.add(new FieldIssue("period_end", "El periodo debe empezar antes de terminar y no pasar de un año."));
        }
        List<String> sections = sections(b, issues);
        if (!issues.isEmpty()) {
            return access.invalid(request, issues);
        }
        UUID actor = access.caller().userId();
        ReportStore.Report r = service.request(spaceId, kind, from, to, format, sections, actor);
        events.publishEvent(new AuditRequested("report.requested", "report", r.id(), spaceId, actor,
                Map.of("kind", kind, "format", format)));
        return ResponseEntity.status(202).body(view(r, "none"));
    }

    @GetMapping("/api/v1/spaces/{space_id}/reports/{report_id}/download")
    ResponseEntity<?> download(@PathVariable("space_id") UUID spaceId, @PathVariable("report_id") UUID reportId,
                               HttpServletRequest request) {
        Optional<ResponseEntity<?>> denied = access.checkSpace(spaceId, ReportingAccess.STAFF, request);
        if (denied.isPresent()) {
            return denied.get();
        }
        Optional<ReportStore.Report> r = store.find(spaceId, reportId);
        if (r.isEmpty()) {
            return access.status(request, 404);
        }
        return service.download(r.get()).<ResponseEntity<?>>map(d -> {
            // SR-08: cada URL emitida deja huella de quién exportó qué y en qué formato; la URL no se guarda.
            events.publishEvent(new AuditRequested("report.exported", "report", reportId, spaceId, access.caller().userId(),
                    Map.of("report_id", reportId.toString(), "format", r.get().format())));
            return ResponseEntity.ok(Map.of("url", d.url(), "expires_at", d.expiresAt()));
        }).orElseGet(() -> access.status(request, 409));
    }

    static Map<String, Object> view(ReportStore.Report r, String summaryStatus) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("report_id", r.id());
        m.put("kind", r.kind());
        m.put("period_start", r.periodStart());
        m.put("period_end", r.periodEnd());
        m.put("format", r.format());
        m.put("sections", r.sections());
        m.put("status", r.status());
        m.put("created_at", r.createdAt());
        m.put("finished_at", r.finishedAt());
        m.put("summary_status", summaryStatus);
        return m;
    }

    private static String text(JsonNode b, String key) {
        JsonNode n = b.path(key);
        return n.isString() ? n.asString() : null;
    }

    private static LocalDate date(JsonNode b, String key, List<FieldIssue> issues) {
        try {
            String s = text(b, key);
            if (s != null) {
                return LocalDate.parse(s);
            }
        } catch (DateTimeParseException e) {
            // Se informa abajo como campo inválido.
        }
        issues.add(new FieldIssue(key, "Usa una fecha con el formato AAAA-MM-DD."));
        return null;
    }

    private static List<String> sections(JsonNode b, List<FieldIssue> issues) {
        if (!b.has("sections")) {
            return List.of();
        }
        JsonNode n = b.path("sections");
        List<String> out = new ArrayList<>();
        if (n.isArray()) {
            n.forEach(s -> out.add(s.isString() ? s.asString() : "?"));
        }
        if (!n.isArray() || out.isEmpty() || out.stream().distinct().count() != out.size()
                || !ReportService.ALL_SECTIONS.containsAll(out)) {
            issues.add(new FieldIssue("sections", "Elige al menos una sección del reporte, sin repetir."));
        }
        return out;
    }
}
