package pe.edu.pucp.tesis.spazia.space.internal;

import jakarta.servlet.http.HttpServletRequest;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import pe.edu.pucp.tesis.spazia.shared.Cursor;
import pe.edu.pucp.tesis.spazia.shared.LiveStateSource;
import pe.edu.pucp.tesis.spazia.shared.SpaceAccessPolicy;
import pe.edu.pucp.tesis.spazia.shared.web.FieldIssue;
import pe.edu.pucp.tesis.spazia.shared.web.ProblemFactory;

/**
 * FE-98 (03 D-11, AP-02): condición actual de varios espacios en una sola lectura. El servidor interseca {@code space_ids} con el
 * alcance de la sesión y omite en silencio los que quedan fuera (INV-05); nunca confirma que un espacio ajeno existe. Solo lectura.
 */
@RestController
class SpaceConditionsController {

    private static final Set<String> READ = Set.of("user", "operator", "admin");
    private static final int MAX = 50;

    private final SpaceStore store;
    private final SpaceAccessPolicy access;
    private final LiveStateSource live;
    private final ProblemFactory problems;

    SpaceConditionsController(SpaceStore store, SpaceAccessPolicy access, LiveStateSource live, ProblemFactory problems) {
        this.store = store;
        this.access = access;
        this.live = live;
        this.problems = problems;
    }

    @GetMapping("/api/v1/space-conditions")
    @Transactional(readOnly = true)
    ResponseEntity<?> list(@RequestParam(name = "space_ids", required = false) String spaceIds, HttpServletRequest request) {
        Set<UUID> wanted = new LinkedHashSet<>();
        if (spaceIds != null && !spaceIds.isBlank()) {
            try {
                for (String id : spaceIds.split(",")) {
                    wanted.add(UUID.fromString(id.strip()));
                }
            } catch (IllegalArgumentException e) {
                return problems.response(request, 400, List.of(new FieldIssue("space_ids", "Los espacios van como identificadores separados por coma.")));
            }
            if (wanted.size() > MAX) {
                return problems.response(request, 400, List.of(new FieldIssue("space_ids", "Se piden como máximo " + MAX + " espacios.")));
            }
        } else {
            wanted.addAll(allInScope());
        }
        List<Map<String, Object>> items = new ArrayList<>();
        for (UUID id : wanted) {
            if (access.check(id, READ) == SpaceAccessPolicy.Decision.ALLOWED) {
                live.current(id).ifPresent(items::add);
            }
        }
        return ResponseEntity.ok(Map.of("items", items));
    }

    /** Hasta {@value #MAX} espacios del alcance de la sesión, por orden de alta. */
    private List<UUID> allInScope() {
        List<UUID> ids = new ArrayList<>();
        Cursor after = null;
        while (ids.size() < MAX) {
            List<SpaceStore.Row> batch = store.page(after, 100);
            for (SpaceStore.Row r : batch) {
                after = new Cursor(r.createdAt(), r.spaceId());
                if (ids.size() < MAX && access.check(r.spaceId(), READ) == SpaceAccessPolicy.Decision.ALLOWED) {
                    ids.add(r.spaceId());
                }
            }
            if (batch.size() < 100) {
                break;
            }
        }
        return ids;
    }
}
