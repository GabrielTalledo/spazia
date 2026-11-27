package pe.edu.pucp.tesis.spazia.shared.metrics.backup;

import jakarta.servlet.http.HttpServletRequest;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import pe.edu.pucp.tesis.spazia.shared.metrics.backup.BackupDrillStore.Drill;
import pe.edu.pucp.tesis.spazia.shared.Actor;
import pe.edu.pucp.tesis.spazia.shared.AuditRequested;
import pe.edu.pucp.tesis.spazia.shared.Cursor;
import pe.edu.pucp.tesis.spazia.shared.web.FieldIssue;
import pe.edu.pucp.tesis.spazia.shared.web.ProblemFactory;
import tools.jackson.databind.JsonNode;

/**
 * {@code getBackupStatus}, {@code listBackupDrills}, {@code recordBackupDrill} y {@code updateBackupDrill} (FE-97, CP-30): solo el
 * administrador; cada ensayo registrado o cerrado se audita por {@link AuditRequested} (DLT-019), sin depender de {@code audit}.
 * La tabla {@code backup_drill} es de la migración de operations; aquí solo se lee y escribe por SQL.
 */
@RestController
class BackupController {

    private final BackupStatusService status;
    private final BackupDrillStore drills;
    private final ApplicationEventPublisher events;
    private final TransactionTemplate tx;
    private final ProblemFactory problems;

    BackupController(BackupStatusService status, BackupDrillStore drills, ApplicationEventPublisher events,
                     TransactionTemplate tx, ProblemFactory problems) {
        this.status = status;
        this.drills = drills;
        this.events = events;
        this.tx = tx;
        this.problems = problems;
    }

    @GetMapping("/api/v1/backups")
    ResponseEntity<?> backups(HttpServletRequest request) {
        Actor admin = admin();
        return admin == null ? problems.response(request, 403, null)
                : ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(status.status());
    }

    @GetMapping("/api/v1/backup-drills")
    ResponseEntity<?> list(@RequestParam(name = "cursor", required = false) String cursor,
                           @RequestParam(name = "limit", required = false) Integer limit, HttpServletRequest request) {
        if (admin() == null) {
            return problems.response(request, 403, null);
        }
        int size = limit == null ? 50 : limit;
        Cursor after;
        try {
            after = cursor == null || cursor.isBlank() ? null : Cursor.decode(cursor);
        } catch (IllegalArgumentException e) {
            return problems.response(request, 400, List.of(new FieldIssue("cursor", "El cursor no es válido.")));
        }
        if (size < 1 || size > 100 || (cursor != null && cursor.length() > 200)) {
            return problems.response(request, 400, List.of(new FieldIssue("limit", "El tamaño de página va de 1 a 100.")));
        }
        List<Drill> rows = new ArrayList<>(drills.page(after, size));
        String next = null;
        if (rows.size() > size) {
            rows = rows.subList(0, size);
            Drill last = rows.get(size - 1);
            next = new Cursor(last.startedAt(), last.id()).encode();
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("items", rows.stream().map(Drill::view).toList());
        out.put("next_cursor", next);
        return ResponseEntity.ok(out);
    }

    @PostMapping("/api/v1/backup-drills")
    ResponseEntity<?> record(@RequestBody(required = false) JsonNode body, HttpServletRequest request) {
        Actor admin = admin();
        return admin == null ? problems.response(request, 403, null) : save(UUID.randomUUID(), body, null, admin, request);
    }

    @PatchMapping("/api/v1/backup-drills/{backup_drill_id}")
    ResponseEntity<?> update(@PathVariable("backup_drill_id") UUID id, @RequestBody(required = false) JsonNode body,
                             HttpServletRequest request) {
        Actor admin = admin();
        if (admin == null) {
            return problems.response(request, 403, null);
        }
        var current = drills.find(id);
        if (current.isEmpty()) {
            return problems.response(request, 404, null);
        }
        if (!"running".equals(current.get().outcome())) {
            return problems.response(request, 409, "backup_drill_closed", null);
        }
        return save(id, body, current.get(), admin, request);
    }

    private ResponseEntity<?> save(UUID id, JsonNode body, Drill current, Actor admin, HttpServletRequest request) {
        List<FieldIssue> issues = new ArrayList<>();
        Drill d = BackupDrillRules.merge(id, body, current, issues);
        if (d != null && issues.isEmpty()) {
            issues.addAll(BackupDrillRules.shape(d));
        }
        if (!issues.isEmpty()) {
            return problems.response(request, 400, issues);
        }
        List<FieldIssue> rules = BackupDrillRules.business(d);
        if (!rules.isEmpty()) {
            return problems.response(request, 422, "backup_drill_rules", rules);
        }
        boolean created = current == null;
        Boolean done = tx.execute(s -> {
            if (created) {
                drills.insert(d);
            } else if (drills.updateRunning(d) == 0) {
                return false;
            }
            Map<String, Object> detail = new LinkedHashMap<>();
            detail.put("outcome", d.outcome());
            detail.put("source_kind", d.sourceKind());
            detail.put("rto_seconds", d.rtoSeconds());
            detail.put("rpo_seconds", d.rpoSeconds());
            events.publishEvent(new AuditRequested(created ? "backup_drill.recorded" : "backup_drill.updated", "backup_drill", id, null,
                    admin.userId(), detail));
            return true;
        });
        if (!Boolean.TRUE.equals(done)) {
            return problems.response(request, 409, "backup_drill_closed", null);
        }
        return ResponseEntity.status(created ? 201 : 200).body(d.view());
    }

    private static Actor admin() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || auth.getAuthorities().stream().noneMatch(a -> a.getAuthority().equals("ROLE_admin"))) {
            return null;
        }
        return auth.getPrincipal() instanceof Actor actor ? actor : null;
    }
}
