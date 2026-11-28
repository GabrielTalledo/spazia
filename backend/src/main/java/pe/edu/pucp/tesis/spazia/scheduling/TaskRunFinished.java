package pe.edu.pucp.tesis.spazia.scheduling;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/** Evento: terminó una ejecución de tarea programada (SPEC-022 §2.1 F); {@code spaceId} vacío en las globales, que no generan webhook. */
public record TaskRunFinished(UUID taskRunId, UUID scheduledTaskId, Optional<UUID> spaceId, String kind, String status,
                              Instant scheduledFor, Instant finishedAt) {
}
