package pe.edu.pucp.tesis.spazia.reporting.internal.quality;

import jakarta.servlet.http.HttpServletRequest;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import pe.edu.pucp.tesis.spazia.reporting.internal.indicators.ReportingAccess;
import pe.edu.pucp.tesis.spazia.shared.web.FieldIssue;

/**
 * Rutas de calidad del dato (FE-47, DLT-036): por espacio para el personal de su alcance y por nodo, ruta global, solo para
 * {@code admin}.
 */
@RestController
class QualityController {

    private final ReportingAccess access;
    private final QualityService service;

    QualityController(ReportingAccess access, QualityService service) {
        this.access = access;
        this.service = service;
    }

    @GetMapping("/api/v1/spaces/{space_id}/data-quality")
    ResponseEntity<?> space(@PathVariable("space_id") UUID spaceId, @RequestParam(name = "window", required = false) String window,
                            HttpServletRequest request) {
        Optional<ResponseEntity<?>> denied = access.checkSpace(spaceId, ReportingAccess.STAFF, request);
        if (denied.isPresent()) {
            return denied.get();
        }
        Optional<QualityService.Window> w = window(window);
        if (w.isEmpty()) {
            return invalidWindow(request);
        }
        List<Map<String, Object>> out = service.nodesOf(spaceId, w.get()).stream()
                .map(id -> service.node(id, w.get())).flatMap(Optional::stream).map(QualityController::view).toList();
        return ResponseEntity.ok(out);
    }

    @GetMapping("/api/v1/nodes/{node_id}/data-quality")
    ResponseEntity<?> node(@PathVariable("node_id") UUID nodeId, @RequestParam(name = "window", required = false) String window,
                           HttpServletRequest request) {
        Optional<ResponseEntity<?>> denied = access.requireRole(access.caller(), ReportingAccess.ADMIN, request);
        if (denied.isPresent()) {
            return denied.get();
        }
        Optional<QualityService.Window> w = window(window);
        if (w.isEmpty()) {
            return invalidWindow(request);
        }
        return service.node(nodeId, w.get()).<ResponseEntity<?>>map(q -> ResponseEntity.ok(view(q)))
                .orElseGet(() -> access.status(request, 404));
    }

    private static Optional<QualityService.Window> window(String text) {
        return text == null ? Optional.of(QualityService.Window.H24) : QualityService.Window.of(text);
    }

    private ResponseEntity<?> invalidWindow(HttpServletRequest request) {
        return access.invalid(request, List.of(new FieldIssue("window", "La ventana debe ser 6h, 24h o 7d.")));
    }

    private static Map<String, Object> view(QualityService.NodeQuality q) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("node_id", q.nodeId());
        m.put("node_name", q.nodeName());
        m.put("space_id", q.spaceId());
        m.put("window", q.window().wire());
        m.put("from", q.from());
        m.put("to", q.to());
        m.put("completeness", q.completeness());
        m.put("age_p50_s", q.ageP50s());
        m.put("age_p95_s", q.ageP95s());
        m.put("gap_count", q.gapCount());
        m.put("gaps", q.gaps().stream().map(g -> Map.of("from", g.from(), "to", g.to())).toList());
        Map<String, Object> hop = new LinkedHashMap<>();
        hop.put("edge", q.edgeMs());
        hop.put("ingest", q.ingestMs());
        hop.put("store", q.storeMs());
        m.put("hop_latency_p95_ms", hop);
        return m;
    }
}
