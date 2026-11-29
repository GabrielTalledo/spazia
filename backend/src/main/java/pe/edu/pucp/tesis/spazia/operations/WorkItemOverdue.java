package pe.edu.pucp.tesis.spazia.operations;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** Una tarea venció (FE-24, SPEC-029 R13): etapa {@code reminder} o {@code escalation} y a quién avisar. */
public record WorkItemOverdue(UUID workItemId, UUID spaceId, String stage, List<UUID> recipientIds, String title, LocalDate dueOn) {
}
