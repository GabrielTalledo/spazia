package pe.edu.pucp.tesis.spazia.alerting;

import java.time.Instant;
import java.util.UUID;

/**
 * Evento: una alerta cambió de estado (RF-12, RF-13). {@code change} es {@code opened}, {@code acknowledged}, {@code escalated},
 * {@code closing}, {@code reopened}, {@code silenced} o {@code closed}. {@code quiet} indica silencio nocturno o silenciado activo, para
 * que las notificaciones (F3) no avisen fuera de la plataforma; la alerta siempre queda registrada y visible (INV-10, DLT-015).
 */
public record AlertChanged(UUID alertId, UUID spaceId, UUID alertRuleId, String change, String state, String severity, Instant at,
                           boolean quiet) {
}
