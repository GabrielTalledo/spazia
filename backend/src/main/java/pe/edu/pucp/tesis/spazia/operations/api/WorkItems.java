package pe.edu.pucp.tesis.spazia.operations.api;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Tablero de tareas visto por otros módulos (SPEC-029, DPR-075): crear tareas con la identidad de quien actúa (el asistente
 * tras la confirmación T-21) y validar sin efecto antes de proponerlas. La autorización por rol y espacio es de operations.
 */
public interface WorkItems {

    /** Validación previa sin efecto; devuelve los impedimentos en lenguaje humano (lista vacía si se puede crear). */
    List<String> preview(UUID actorId, NewWorkItem request);

    /** Crea la tarea en estado {@code todo}; lanza {@code AccessDeniedException} si el actor no tiene el espacio. */
    UUID create(UUID actorId, NewWorkItem request);

    /** Tarea del espacio; vacío si no existe en ese espacio. */
    Optional<WorkItemView> find(UUID spaceId, UUID workItemId);

    /** Datos de una tarea nueva; los enlaces opcionales deben pertenecer al mismo espacio (FK compuestas). */
    record NewWorkItem(UUID spaceId, String title, String description, Priority priority, LocalDate dueOn, UUID assigneeId,
                       UUID alertId, UUID incidentId, UUID assetId, List<String> checklist) {
    }

    /** Vista mínima de una tarea. */
    record WorkItemView(UUID workItemId, UUID spaceId, String title, Status status, Priority priority, LocalDate dueOn,
                        UUID assigneeId) {
    }

    enum Priority { LOW, MEDIUM, HIGH }

    /** Estado de la tarea; {@code wire} es el valor de la columna {@code status} y del contrato. */
    enum Status {
        PENDING("todo"), IN_PROGRESS("in_progress"), DONE("done");

        private final String wire;

        Status(String wire) {
            this.wire = wire;
        }

        public String wire() {
            return wire;
        }
    }
}
