package pe.edu.pucp.tesis.spazia.operations.internal.board;

import java.time.Clock;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Cambios de la lista de una tarea bajo el bloqueo de su fila; con la tarea cerrada nada se toca (FE-19, SPEC-029 R11). */
@Component
class ChecklistService {

    private final WorkItemStore items;
    private final ChecklistStore checks;
    private final Clock clock;

    ChecklistService(WorkItemStore items, ChecklistStore checks, Clock clock) {
        this.items = items;
        this.checks = checks;
        this.clock = clock;
    }

    @Transactional
    public ChecklistStore.Check add(UUID spaceId, UUID workItemId, String label) {
        open(spaceId, workItemId);
        UUID id = checks.add(workItemId, label);
        return checks.find(workItemId, id).orElseThrow();
    }

    /** {@code label} o {@code done} nulos dejan ese dato como está. */
    @Transactional
    public ChecklistStore.Check change(UUID spaceId, UUID workItemId, UUID checkId, String label, Boolean done, UUID actorId) {
        open(spaceId, workItemId);
        ChecklistStore.Check current = checks.find(workItemId, checkId).orElseThrow(BoardException::notFound);
        if (label != null) {
            checks.rename(checkId, label);
        }
        if (done != null && done != current.done()) {
            checks.mark(checkId, done, actorId, clock.instant());
        }
        return checks.find(workItemId, checkId).orElseThrow();
    }

    @Transactional
    public void delete(UUID spaceId, UUID workItemId, UUID checkId) {
        open(spaceId, workItemId);
        checks.find(workItemId, checkId).orElseThrow(BoardException::notFound);
        checks.delete(checkId);
    }

    private void open(UUID spaceId, UUID workItemId) {
        WorkItemRow row = items.lock(spaceId, workItemId).orElseThrow(BoardException::notFound);
        if ("done".equals(row.status())) {
            throw BoardException.conflict("work_item_closed", "La tarea está cerrada; reábrela para cambiar su lista.");
        }
    }
}
