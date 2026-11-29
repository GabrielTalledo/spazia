package pe.edu.pucp.tesis.spazia.operations.internal.board;

import java.net.URI;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.UnaryOperator;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import pe.edu.pucp.tesis.spazia.audit.AuditTrail;
import pe.edu.pucp.tesis.spazia.operations.WorkItemAssigned;
import pe.edu.pucp.tesis.spazia.operations.api.Assets;
import pe.edu.pucp.tesis.spazia.operations.api.WorkItems.NewWorkItem;
import pe.edu.pucp.tesis.spazia.shared.UserNames;

/**
 * Reglas del tablero (FE-15, FE-19, FE-21; RF-25, D-24): único punto que crea y cambia tareas, para que HTTP, el plan preventivo y el
 * asistente dejen el mismo historial y auditoría. Quien llama ya decidió que el actor tiene el espacio (INV-05).
 */
@Component
public class WorkItemService {

    private final WorkItemStore store;
    private final ChecklistStore checks;
    private final UserNames names;
    private final AuditTrail audit;
    private final ApplicationEventPublisher events;
    private final Clock clock;
    private final Assets assets;

    WorkItemService(WorkItemStore store, ChecklistStore checks, UserNames names, AuditTrail audit, ApplicationEventPublisher events,
                    Clock clock, Assets assets) {
        this.assets = assets;
        this.store = store;
        this.checks = checks;
        this.names = names;
        this.audit = audit;
        this.events = events;
        this.clock = clock;
    }

    /** Dirección de una tarea. */
    public static URI location(UUID spaceId, UUID workItemId) {
        return URI.create("/api/v1/spaces/" + spaceId + "/work-items/" + workItemId);
    }

    /** Crea la tarea en estado {@code todo} con sus enlaces y su lista. */
    @Transactional
    public WorkItemRow create(NewWorkItem request, UUID actorId) {
        validate(request);
        Instant now = clock.instant();
        WorkItemRow row = row(request, null, now);
        try {
            store.insert(row, actorId, null, null);
        } catch (DuplicateKeyException e) {
            throw BoardException.conflict("work_item_already_open", "Ya hay una tarea abierta para este origen.");
        }
        labels(request).forEach(label -> checks.add(row.id(), label));
        store.event(row.id(), "created", actorId, null, row.status(), now);
        audit.user("operations.work_item.created", "work_item", row.id(), row.spaceId(), actorId, Map.of("origin", row.origin()));
        if (row.alertId() != null) {
            store.event(row.id(), "linked_alert", actorId, null, null, now);
        }
        if (row.incidentId() != null) {
            store.event(row.id(), "linked_incident", actorId, null, null, now);
            store.moveIncident(row.spaceId(), row.incidentId(), "open", "in_progress", now);
        }
        assigned(row);
        return row;
    }

    /** Creación desde el tablero: nace en {@code todo} y, si se pidió otro estado, pasa por las mismas reglas de cambio. */
    @Transactional
    public WorkItemRow createWithStatus(NewWorkItem request, String status, UUID actorId) {
        WorkItemRow row = create(request, actorId);
        return "todo".equals(status) ? row : update(row, row.edited(row.title(), row.description(), status, row.priority(),
                row.assigneeId(), row.assetId(), row.dueOn()), actorId);
    }

    /** Bloquea la tarea del espacio y le aplica la edición; 404 si no es de ese espacio. */
    @Transactional
    public WorkItemRow change(UUID spaceId, UUID workItemId, UnaryOperator<WorkItemRow> edit, UUID actorId) {
        WorkItemRow before = store.lock(spaceId, workItemId).orElseThrow(BoardException::notFound);
        return update(before, edit.apply(before), actorId);
    }

    /** Tarea del plan preventivo (FE-18); falso si la misma ejecución ya la había creado (reintento). */
    @Transactional
    public boolean createFromPlan(NewWorkItem request, UUID createdBy, UUID planItemId, UUID taskRunId) {
        if (store.planRunExists(taskRunId, planItemId)) {
            return false;
        }
        Instant now = clock.instant();
        WorkItemRow row = row(request, "maintenance_plan", now);
        store.insert(row, createdBy, planItemId, taskRunId);
        labels(request).forEach(label -> checks.add(row.id(), label));
        store.event(row.id(), "created", null, null, row.status(), now);
        audit.system("operations.work_item.created", "work_item", row.id(), row.spaceId(), Map.of("origin", row.origin()));
        return true;
    }

    /** Aplica los cambios sobre la fila bloqueada por el llamador y deja una fila de historial por cada valor cambiado (R3). */
    @Transactional
    public WorkItemRow update(WorkItemRow before, WorkItemRow after, UUID actorId) {
        if ("done".equals(before.status()) && "done".equals(after.status())) {
            throw BoardException.conflict("work_item_closed", "La tarea está cerrada; reábrela para cambiarla.");
        }
        boolean reassigned = !Objects.equals(before.assigneeId(), after.assigneeId());
        if (reassigned) {
            requireAssignee(after.spaceId(), after.assigneeId());
        }
        if (!Objects.equals(before.assetId(), after.assetId())) {
            requireAsset(after.spaceId(), after.assetId());
        }
        boolean closing = "done".equals(after.status());
        if (closing) {
            requireComplete(before.id());
        }
        Instant now = clock.instant();
        WorkItemRow saved = new WorkItemRow(before.id(), before.spaceId(), after.title(), after.description(), after.status(),
                after.priority(), after.assigneeId(), before.alertId(), before.incidentId(), after.assetId(), after.dueOn(),
                before.sourceTask(), before.createdAt(), closing ? now : null, before.remindedAt(), before.escalatedAt());
        try {
            store.update(saved, !Objects.equals(before.dueOn(), after.dueOn()), now);
        } catch (DuplicateKeyException e) {
            throw BoardException.conflict("work_item_already_open", "Ya hay otra tarea abierta para el mismo origen.");
        }
        history(before, saved, actorId, now);
        if (closing && saved.incidentId() != null) {
            store.moveIncident(saved.spaceId(), saved.incidentId(), "in_progress", "resolved", now);
        }
        if (reassigned) {
            assigned(saved);
        }
        return saved;
    }

    /** Lanza el rechazo que tendría crear la tarea, sin efecto. */
    void validate(NewWorkItem request) {
        requireAssignee(request.spaceId(), request.assigneeId());
        requireAsset(request.spaceId(), request.assetId());
        if (request.alertId() != null) {
            if (!store.alertExists(request.spaceId(), request.alertId())) {
                throw BoardException.notFound();
            }
            requireNoneOpen(request.spaceId(), "alert_id", request.alertId());
        }
        if (request.incidentId() != null) {
            if (!store.incidentExists(request.spaceId(), request.incidentId())) {
                throw BoardException.notFound();
            }
            requireNoneOpen(request.spaceId(), "incident_id", request.incidentId());
        }
    }

    private void requireNoneOpen(UUID spaceId, String column, UUID sourceId) {
        store.openFor(spaceId, column, sourceId).ifPresent(id -> {
            throw BoardException.alreadyOpen(location(spaceId, id), id);
        });
    }

    private void requireAssignee(UUID spaceId, UUID assigneeId) {
        if (assigneeId != null && !store.isStaffOf(spaceId, assigneeId)) {
            throw BoardException.unprocessable("assignee_invalid", "assignee_id", "La persona responsable debe operar este espacio.");
        }
    }

    /** El activo debe ser del espacio de la tarea (SPEC-030 R2) y no estar retirado (R4); la FK compuesta lo respalda en la base. */
    private void requireAsset(UUID spaceId, UUID assetId) {
        if (assetId == null) {
            return;
        }
        Assets.AssetRef asset = assets.find(spaceId, assetId)
                .orElseThrow(() -> BoardException.unprocessable("asset_invalid", "asset_id", "El activo no pertenece a este espacio."));
        if ("retired".equals(asset.status())) {
            throw BoardException.unprocessable("asset_invalid", "asset_id", "El activo está retirado; elige otro.");
        }
    }

    private void requireComplete(UUID workItemId) {
        int pending = checks.pending(workItemId);
        if (pending > 0) {
            throw BoardException.unprocessable("checklist_incomplete", "status",
                    "Quedan " + pending + " puntos pendientes en la lista.");
        }
    }

    private WorkItemRow row(NewWorkItem r, String sourceTask, Instant now) {
        return new WorkItemRow(UUID.randomUUID(), r.spaceId(), r.title(), r.description() == null ? "" : r.description(), "todo",
                r.priority() == null ? "medium" : r.priority().name().toLowerCase(Locale.ROOT), r.assigneeId(), r.alertId(), r.incidentId(), r.assetId(), r.dueOn(),
                sourceTask, now, null, null, null);
    }

    private static List<String> labels(NewWorkItem request) {
        return request.checklist() == null ? List.of() : request.checklist();
    }

    private void history(WorkItemRow before, WorkItemRow after, UUID actorId, Instant now) {
        change("status_changed", before.status(), after.status(), after, actorId, now);
        change("priority_changed", before.priority(), after.priority(), after, actorId, now);
        change("title_changed", before.title(), after.title(), after, actorId, now);
        change("due_changed", date(before.dueOn()), date(after.dueOn()), after, actorId, now);
        if (!Objects.equals(before.assigneeId(), after.assigneeId())) {
            record("assignee_changed", name(before.assigneeId()), name(after.assigneeId()), after, actorId, now);
        }
    }

    private void change(String kind, String from, String to, WorkItemRow row, UUID actorId, Instant now) {
        if (!Objects.equals(from, to)) {
            record(kind, from, to, row, actorId, now);
        }
    }

    private void record(String kind, String from, String to, WorkItemRow row, UUID actorId, Instant now) {
        store.event(row.id(), kind, actorId, from, to, now);
        audit.user("operations.work_item." + kind, "work_item", row.id(), row.spaceId(), actorId, Map.of());
    }

    private void assigned(WorkItemRow row) {
        if (row.assigneeId() != null) {
            events.publishEvent(new WorkItemAssigned(row.id(), row.spaceId(), row.assigneeId(), row.title()));
        }
    }

    private String name(UUID userId) {
        return userId == null ? null : names.displayNames(List.of(userId)).get(userId);
    }

    private static String date(LocalDate date) {
        return date == null ? null : date.toString();
    }
}
