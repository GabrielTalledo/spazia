package pe.edu.pucp.tesis.spazia.operations.internal.board;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Component;
import pe.edu.pucp.tesis.spazia.assistant.api.ProposedActionHandler;
import pe.edu.pucp.tesis.spazia.operations.api.WorkItems;
import pe.edu.pucp.tesis.spazia.shared.SpaceAccessPolicy;

/**
 * Crear la tarea confirmada (T-21 {@code create_work_item}; SPEC-028 §2.2, R11, R15, SPEC-029, INV-09, INV-05): usa el puerto
 * {@link WorkItems}, que autoriza y valida con las reglas del tablero; la tarea queda en el espacio de la propuesta.
 */
@Component
class WorkItemActionHandler implements ProposedActionHandler {

    private static final Set<String> STAFF = Set.of("operator", "admin");
    private static final Set<String> FIELDS = Set.of("title", "description", "priority", "due_on", "alert_id");
    private static final Map<String, WorkItems.Priority> PRIORITIES = Map.of("low", WorkItems.Priority.LOW, "medium",
            WorkItems.Priority.MEDIUM, "high", WorkItems.Priority.HIGH);
    private static final Map<WorkItems.Priority, String> LABELS = Map.of(WorkItems.Priority.LOW, "baja", WorkItems.Priority.MEDIUM,
            "media", WorkItems.Priority.HIGH, "alta");
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("dd/MM/yyyy");

    private final WorkItems workItems;
    private final SpaceAccessPolicy policy;

    WorkItemActionHandler(WorkItems workItems, SpaceAccessPolicy policy) {
        this.workItems = workItems;
        this.policy = policy;
    }

    @Override
    public ActionKind kind() {
        return ActionKind.WORK_ITEM;
    }

    @Override
    public Preview preview(ActionRequest r) {
        authorize(r);
        WorkItems.NewWorkItem item = read(r);
        List<String> problems = workItems.preview(r.actorId(), item);
        if (!problems.isEmpty()) {
            throw new ActionRejected("policy_violation", problems.getFirst());
        }
        String due = item.dueOn() == null ? " Sin fecha límite." : " Vence el " + DAY.format(item.dueOn()) + ".";
        return new Preview("Crear tarea", "Se creará en el tablero de tareas con prioridad " + LABELS.get(item.priority()) + "." + due, -1);
    }

    @Override
    public Outcome execute(ActionRequest r) {
        authorize(r);
        try {
            return new Outcome("work_item", workItems.create(r.actorId(), read(r)));
        } catch (AccessDeniedException e) {
            throw new ActionRejected("out_of_scope", "No tienes permiso para crear tareas en este espacio.");
        } catch (BoardException e) {
            throw e.status() == 404
                    ? new ActionRejected("target_not_found", "El origen indicado no existe en este espacio.")
                    : new ActionRejected("policy_violation", e.getMessage());
        }
    }

    /** Rol y ámbito vigentes de la sesión que propone o confirma. */
    private void authorize(ActionRequest r) {
        if (policy.check(r.spaceId(), STAFF) != SpaceAccessPolicy.Decision.ALLOWED) {
            throw new ActionRejected("out_of_scope", "No tienes permiso para crear tareas en este espacio.");
        }
    }

    private static WorkItems.NewWorkItem read(ActionRequest r) {
        Map<String, Object> p = r.params();
        require(FIELDS.containsAll(p.keySet()), "La tarea tiene datos que no se admiten.");
        String title = p.get("title") instanceof String t ? t.strip() : "";
        require(!title.isEmpty() && title.length() <= 120, "El título debe tener entre 1 y 120 caracteres.");
        Object description = p.get("description");
        require(description == null || description instanceof String d && d.length() <= 2000,
                "La descripción admite hasta 2000 caracteres.");
        Object priority = p.get("priority") == null ? "medium" : p.get("priority");
        require(priority instanceof String s && PRIORITIES.containsKey(s), "Elige prioridad baja, media o alta.");
        return new WorkItems.NewWorkItem(r.spaceId(), title, description == null ? null : ((String) description).strip(),
                PRIORITIES.get((String) priority), due(p.get("due_on")), null, alert(p.get("alert_id")), null, null, null);
    }

    private static LocalDate due(Object value) {
        if (value == null) {
            return null;
        }
        try {
            return LocalDate.parse(String.valueOf(value));
        } catch (DateTimeParseException e) {
            throw new ActionRejected("policy_violation", "La fecha límite no es válida.");
        }
    }

    private static UUID alert(Object value) {
        if (value == null) {
            return null;
        }
        try {
            return UUID.fromString(String.valueOf(value));
        } catch (IllegalArgumentException e) {
            throw new ActionRejected("target_not_found", "La alerta indicada no existe en este espacio.");
        }
    }

    private static void require(boolean ok, String message) {
        if (!ok) {
            throw new ActionRejected("policy_violation", message);
        }
    }
}
