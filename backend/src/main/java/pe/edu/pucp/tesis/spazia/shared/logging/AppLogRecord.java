package pe.edu.pucp.tesis.spazia.shared.logging;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/** Registro de aplicación ya normalizado para la tabla {@code app_log} (D-18): sin referencias al evento de logback ni a hilos. */
record AppLogRecord(Instant ts, String level, String module, String message, UUID correlationId, UUID msgId, String traceparent,
                    UUID spaceId, Map<String, String> context) {
}
