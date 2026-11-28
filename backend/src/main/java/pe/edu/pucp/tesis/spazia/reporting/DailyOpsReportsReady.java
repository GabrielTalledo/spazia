package pe.edu.pucp.tesis.spazia.reporting;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** Evento: los partes diarios de la fecha están listos (SPEC-021 §2.2); {@code runId} = nameUUIDFromBytes("daily_ops:" + reportDate). */
public record DailyOpsReportsReady(UUID runId, LocalDate reportDate, List<UUID> dailyOpsReportIds, Instant occurredAt) {
}
