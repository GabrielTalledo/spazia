package pe.edu.pucp.tesis.spazia.operations.internal.board;

import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import pe.edu.pucp.tesis.spazia.operations.api.WorkItems;

/**
 * Puerto {@link WorkItems} (SPEC-029 §2.2, DPR-075): la autorización se decide con el actor recibido, leído de la base, porque quien
 * llama puede no ser una petición del tablero (INV-05, INV-09).
 */
@Component
class WorkItemsPort implements WorkItems {

    private final WorkItemService service;
    private final WorkItemStore store;

    WorkItemsPort(WorkItemService service, WorkItemStore store) {
        this.service = service;
        this.store = store;
    }

    @Override
    public List<String> preview(UUID actorId, NewWorkItem request) {
        if (!store.isStaffOf(request.spaceId(), actorId)) {
            return List.of("No tienes permiso para crear tareas en este espacio.");
        }
        if (request.title() == null || request.title().isBlank() || request.title().length() > 120) {
            return List.of("El título debe tener entre 1 y 120 caracteres.");
        }
        List<String> labels = request.checklist() == null ? List.of() : request.checklist();
        if (labels.size() > WorkItemInput.MAX_CHECKS
                || labels.stream().anyMatch(label -> label.isBlank() || label.length() > 120)) {
            return List.of("La lista admite hasta 30 puntos de 1 a 120 caracteres.");
        }
        try {
            service.validate(request);
            return List.of();
        } catch (BoardException e) {
            return List.of(e.status() == 404 ? "El origen indicado no existe en este espacio." : e.getMessage());
        }
    }

    @Override
    @Transactional
    public UUID create(UUID actorId, NewWorkItem request) {
        if (!store.isStaffOf(request.spaceId(), actorId)) {
            throw new AccessDeniedException("Sin acceso al espacio");
        }
        return service.create(request, actorId).id();
    }

    @Override
    public Optional<WorkItemView> find(UUID spaceId, UUID workItemId) {
        return store.find(spaceId, workItemId).map(w -> new WorkItemView(w.id(), w.spaceId(), w.title(), status(w.status()),
                Priority.valueOf(w.priority().toUpperCase(Locale.ROOT)), w.dueOn(), w.assigneeId()));
    }

    private static Status status(String wire) {
        return switch (wire) {
            case "done" -> Status.DONE;
            case "in_progress" -> Status.IN_PROGRESS;
            default -> Status.PENDING;
        };
    }
}
