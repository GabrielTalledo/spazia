package pe.edu.pucp.tesis.spazia.assistant.internal.admin;

import jakarta.servlet.http.HttpServletRequest;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import pe.edu.pucp.tesis.spazia.assistant.internal.model.ModelGateway;
import pe.edu.pucp.tesis.spazia.shared.Cursor;
import pe.edu.pucp.tesis.spazia.shared.web.FieldIssue;
import pe.edu.pucp.tesis.spazia.shared.web.ProblemFactory;

/**
 * Panel de IA del administrador (FE-116, SPEC-020 R9): uso, costo, caché y bloqueos por capa, y el listado de llamadas con solo
 * metadatos. Nunca expone texto de preguntas ni respuestas; un rol distinto de admin recibe 403 (INV-05). Los topes y el
 * interruptor se cambian en las rutas de configuración del asistente.
 */
@RestController
class AiAdminController {

    private static final ZoneId LIMA = ZoneId.of("America/Lima");
    private static final int MAX_DAYS = 92;
    private static final int MAX_CSV_ROWS = 10_000;
    private static final Set<String> GROUPS = Set.of("day", "space", "role", "feature");
    private static final Set<String> FEATURES = Set.of("assistant", "report_summary", "daily_ops");
    private static final Set<String> STATUSES = Set.of("reserved", "answered", "refused", "failed", "released");

    private final AiUsageStore store;
    private final ModelGateway gateway;
    private final ProblemFactory problems;

    AiAdminController(AiUsageStore store, ModelGateway gateway, ProblemFactory problems) {
        this.store = store;
        this.gateway = gateway;
        this.problems = problems;
    }

    @GetMapping("/api/v1/assistant/usage")
    ResponseEntity<?> usage(@RequestParam("from") String from, @RequestParam("to") String to,
                            @RequestParam(name = "space_id", required = false) UUID space,
                            @RequestParam(name = "group_by", defaultValue = "day") String groupBy, Authentication auth,
                            HttpServletRequest request) {
        if (!admin(auth)) {
            return problems.response(request, 403, null);
        }
        LocalDate f;
        LocalDate t;
        try {
            f = LocalDate.parse(from);
            t = LocalDate.parse(to);
        } catch (DateTimeParseException e) {
            return problems.response(request, 400, List.of(new FieldIssue("from", "Usa fechas con el formato AAAA-MM-DD.")));
        }
        if (!GROUPS.contains(groupBy)) {
            return problems.response(request, 400, List.of(new FieldIssue("group_by", "Elige día, espacio, rol o función.")));
        }
        if (t.isBefore(f) || ChronoUnit.DAYS.between(f, t) + 1 > MAX_DAYS) {
            return problems.response(request, 400, "invalid_range",
                    List.of(new FieldIssue("to", "El rango debe ser válido y no pasar de 92 días.")));
        }
        Instant start = f.atStartOfDay(LIMA).toInstant();
        Instant end = t.plusDays(1).atStartOfDay(LIMA).toInstant();
        AiUsageStore.Bucket total = store.usage(null, start, end, space).stream().findFirst().orElseGet(AiUsageStore.Bucket::new);
        List<Map<String, Object>> groups = new ArrayList<>();
        store.usage(groupBy, start, end, space).stream().sorted((a, b) -> a.key.compareTo(b.key)).forEach(b -> groups.add(b.view(true)));
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("from", f);
        body.put("to", t);
        body.put("group_by", groupBy);
        body.put("provider_status", !gateway.configured() ? "unknown" : gateway.circuitOpen() ? "unavailable" : "available");
        body.put("totals", total.view(false));
        body.put("groups", groups);
        return ResponseEntity.ok(body);
    }

    @GetMapping("/api/v1/assistant/calls")
    ResponseEntity<?> calls(@RequestParam(name = "from", required = false) String from, @RequestParam(name = "to", required = false) String to,
                            @RequestParam(name = "space_id", required = false) UUID space,
                            @RequestParam(name = "feature", required = false) String feature,
                            @RequestParam(name = "status", required = false) String status,
                            @RequestParam(name = "cursor", required = false) String cursor,
                            @RequestParam(name = "limit", defaultValue = "50") int limit,
                            @RequestHeader(name = HttpHeaders.ACCEPT, required = false) String accept, Authentication auth,
                            HttpServletRequest request) {
        if (!admin(auth)) {
            return problems.response(request, 403, null);
        }
        List<FieldIssue> issues = new ArrayList<>();
        Instant f = instant(from, "from", issues);
        Instant t = instant(to, "to", issues);
        Cursor c = cursor(cursor, issues);
        check(feature, FEATURES, "feature", issues);
        check(status, STATUSES, "status", issues);
        limit(limit, issues);
        if (!issues.isEmpty()) {
            return problems.response(request, 400, issues);
        }
        List<Instant> stamps = new ArrayList<>();
        List<UUID> ids = new ArrayList<>();
        if (accept != null && accept.contains("text/csv")) {
            return csv(store.calls(f, t, space, feature, status, null, null, MAX_CSV_ROWS + 1, stamps, ids), request);
        }
        List<Map<String, Object>> rows = store.calls(f, t, space, feature, status, c == null ? null : c.ts(), c == null ? null : c.id(),
                limit + 1, stamps, ids);
        return ResponseEntity.ok(page(rows, stamps, ids, limit));
    }

    /** El archivo lleva todas las filas filtradas; si no caben, se pide acotar en vez de entregar un corte silencioso. */
    private ResponseEntity<?> csv(List<Map<String, Object>> rows, HttpServletRequest request) {
        if (rows.size() > MAX_CSV_ROWS) {
            return problems.response(request, 422, "too_many_rows",
                    List.of(new FieldIssue("from", "Hay más de 10 000 llamadas; acota el periodo o los filtros.")));
        }
        String name = "consumo-asistente-" + LocalDate.now(LIMA) + ".csv";
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(name).build().toString())
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .contentType(new MediaType("text", "csv", StandardCharsets.UTF_8))
                .body(AiCallsCsv.write(rows).getBytes(StandardCharsets.UTF_8));
    }

    @GetMapping("/api/v1/assistant/blocks")
    ResponseEntity<?> blocks(@RequestParam(name = "from", required = false) String from, @RequestParam(name = "to", required = false) String to,
                             @RequestParam(name = "layer", required = false) String layer,
                             @RequestParam(name = "cursor", required = false) String cursor,
                             @RequestParam(name = "limit", defaultValue = "50") int limit, Authentication auth, HttpServletRequest request) {
        if (!admin(auth)) {
            return problems.response(request, 403, null);
        }
        List<FieldIssue> issues = new ArrayList<>();
        Instant f = instant(from, "from", issues);
        Instant t = instant(to, "to", issues);
        Cursor c = cursor(cursor, issues);
        check(layer, Set.copyOf(AiUsageStore.LAYERS), "layer", issues);
        limit(limit, issues);
        if (!issues.isEmpty()) {
            return problems.response(request, 400, issues);
        }
        List<Instant> stamps = new ArrayList<>();
        List<UUID> ids = new ArrayList<>();
        List<Map<String, Object>> rows = store.blocks(f, t, layer, c == null ? null : c.ts(), c == null ? null : c.id(), limit + 1, stamps, ids);
        return ResponseEntity.ok(page(rows, stamps, ids, limit));
    }

    private static Map<String, Object> page(List<Map<String, Object>> rows, List<Instant> stamps, List<UUID> ids, int limit) {
        boolean more = rows.size() > limit;
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("items", more ? rows.subList(0, limit) : rows);
        body.put("next_cursor", more ? new Cursor(stamps.get(limit - 1), ids.get(limit - 1)).encode() : null);
        return body;
    }

    private static Instant instant(String s, String field, List<FieldIssue> issues) {
        if (s == null) {
            return null;
        }
        try {
            return Instant.parse(s);
        } catch (DateTimeParseException e) {
            issues.add(new FieldIssue(field, "Usa una fecha y hora con el formato AAAA-MM-DDThh:mm:ssZ."));
            return null;
        }
    }

    private static Cursor cursor(String s, List<FieldIssue> issues) {
        try {
            return s == null ? null : Cursor.decode(s);
        } catch (IllegalArgumentException e) {
            issues.add(new FieldIssue("cursor", "El cursor no es válido."));
            return null;
        }
    }

    private static void check(String value, Set<String> allowed, String field, List<FieldIssue> issues) {
        if (value != null && !allowed.contains(value)) {
            issues.add(new FieldIssue(field, "El valor no es válido."));
        }
    }

    private static void limit(int limit, List<FieldIssue> issues) {
        if (limit < 1 || limit > 200) {
            issues.add(new FieldIssue("limit", "Usa un tamaño de página entre 1 y 200."));
        }
    }

    private static boolean admin(Authentication auth) {
        return auth != null && auth.getAuthorities().stream().anyMatch(a -> a.getAuthority().equals("ROLE_admin"));
    }
}
