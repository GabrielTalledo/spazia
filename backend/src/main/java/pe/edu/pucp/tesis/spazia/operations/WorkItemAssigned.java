package pe.edu.pucp.tesis.spazia.operations;

import java.util.UUID;

/** Una tarea quedó asignada a una persona (FE-15, SPEC-029 §2.1); {@code notification} le avisa. */
public record WorkItemAssigned(UUID workItemId, UUID spaceId, UUID assigneeId, String title) {
}
