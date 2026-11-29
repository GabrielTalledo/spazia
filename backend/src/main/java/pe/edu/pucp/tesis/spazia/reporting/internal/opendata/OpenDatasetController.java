package pe.edu.pucp.tesis.spazia.reporting.internal.opendata;

import jakarta.servlet.http.HttpServletRequest;
import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import pe.edu.pucp.tesis.spazia.reporting.internal.indicators.ReportingAccess;
import pe.edu.pucp.tesis.spazia.shared.web.ProblemFactory;

/**
 * Administración de datos abiertos (FE-90, SPEC-030 R17): solo {@code admin}, con 30 escrituras por minuto y persona (DLT-028).
 * El cupo vive en memoria porque el núcleo corre en una sola instancia [SUPUESTO].
 */
@RestController
class OpenDatasetController {

    private static final int WRITES_PER_MINUTE = 30;
    private static final Set<String> KINDS = Set.of("environment", "occupancy");
    private static final Set<String> GRANULARITIES = Set.of("hour", "day");
    private static final Set<String> STATUSES = Set.of("draft", "published", "withdrawn");
    private static final String PATH = "/api/v1/open-data/datasets";

    private final ReportingAccess access;
    private final OpenDatasetService service;
    private final OpenDatasetStore store;
    private final ProblemFactory problems;
    private final Clock clock;
    /** Por persona: minuto en curso y escrituras hechas en él. */
    private final Map<UUID, long[]> writes = new ConcurrentHashMap<>();

    OpenDatasetController(ReportingAccess access, OpenDatasetService service, OpenDatasetStore store, ProblemFactory problems,
                          Clock clock) {
        this.access = access;
        this.service = service;
        this.store = store;
        this.problems = problems;
        this.clock = clock;
    }

    @GetMapping(PATH)
    ResponseEntity<?> list(HttpServletRequest request) {
        return adminOnly(request).orElseGet(() -> ResponseEntity.ok(store.list().stream().map(OpenDatasetController::view)
                .toList()));
    }

    @GetMapping(PATH + "/{dataset_id}")
    ResponseEntity<?> get(@PathVariable("dataset_id") UUID id, HttpServletRequest request) {
        return adminOnly(request).orElseGet(() -> store.find(id)
                .<ResponseEntity<?>>map(d -> ResponseEntity.ok(view(d))).orElseGet(() -> access.status(request, 404)));
    }

    @PostMapping(PATH)
    ResponseEntity<?> create(@RequestBody(required = false) Map<String, Object> body, HttpServletRequest request) {
        Optional<ResponseEntity<?>> refused = adminOnly(request).or(() -> overQuota(request));
        if (refused.isPresent()) {
            return refused.get();
        }
        OpenDatasetInput in = OpenDatasetInput.draft(body);
        in.license();
        String slug = in.slug();
        String title = in.title();
        String description = in.description();
        String kind = in.choice("kind", KINDS);
        String granularity = in.choice("granularity", GRANULARITIES);
        List<String> variables = in.variables();
        List<UUID> spaces = in.spaceIds();
        Integer k = in.kMin();
        var from = in.date("from", false);
        var to = in.date("to", true);
        if (!in.issues.isEmpty()) {
            return access.invalid(request, in.issues);
        }
        var draft = new OpenDatasetStore.Dataset(UUID.randomUUID(), slug, title, description, kind, granularity,
                variables == null ? List.of() : variables, spaces, k == null ? 5 : k, from, to, "draft", null);
        return outcome(request, 201, () -> service.create(draft, access.caller().userId()));
    }

    @PatchMapping(PATH + "/{dataset_id}")
    ResponseEntity<?> patch(@PathVariable("dataset_id") UUID id, @RequestBody(required = false) Map<String, Object> body,
                            HttpServletRequest request) {
        Optional<ResponseEntity<?>> refused = adminOnly(request).or(() -> overQuota(request));
        if (refused.isPresent()) {
            return refused.get();
        }
        OpenDatasetInput in = OpenDatasetInput.patch(body);
        var change = new OpenDatasetService.Change(in.title(), in.description(), in.variables(), in.spaceIds(), in.kMin(),
                in.has("to"), in.date("to", true), in.choice("status", STATUSES));
        if (!in.issues.isEmpty()) {
            return access.invalid(request, in.issues);
        }
        return outcome(request, 200, () -> service.update(id, change, access.caller().userId()));
    }

    private ResponseEntity<?> outcome(HttpServletRequest request, int status, Supplier<OpenDatasetStore.Dataset> action) {
        try {
            return ResponseEntity.status(status).body(view(action.get()));
        } catch (OpenDatasetService.Rejected e) {
            return problems.response(request, e.status, e.code, e.issues);
        }
    }

    private Optional<ResponseEntity<?>> adminOnly(HttpServletRequest request) {
        return access.requireRole(access.caller(), ReportingAccess.ADMIN, request);
    }

    private Optional<ResponseEntity<?>> overQuota(HttpServletRequest request) {
        long minute = clock.instant().getEpochSecond() / 60;
        long[] used = writes.compute(access.caller().userId(),
                (id, w) -> w == null || w[0] != minute ? new long[] {minute, 1} : new long[] {minute, w[1] + 1});
        if (used[1] <= WRITES_PER_MINUTE) {
            return Optional.empty();
        }
        return Optional.of(ResponseEntity.status(429).header("Retry-After", "60")
                .contentType(org.springframework.http.MediaType.APPLICATION_PROBLEM_JSON)
                .body(problems.build(request, 429, null)));
    }

    private static Map<String, Object> view(OpenDatasetStore.Dataset d) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("dataset_id", d.id());
        m.put("slug", d.slug());
        m.put("title", d.title());
        if (d.description() != null) {
            m.put("description", d.description());
        }
        m.put("kind", d.kind());
        m.put("granularity", d.granularity());
        m.put("variables", d.variables());
        m.put("space_ids", d.spaceIds());
        m.put("k_min", d.kMin());
        m.put("license", "CC-BY-4.0");
        m.put("from", d.from().toString());
        m.put("to", d.to() == null ? null : d.to().toString());
        m.put("status", d.status());
        m.put("published_at", d.publishedAt() == null ? null : d.publishedAt().toString());
        return m;
    }
}
