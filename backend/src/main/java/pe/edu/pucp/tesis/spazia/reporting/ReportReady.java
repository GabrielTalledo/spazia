package pe.edu.pucp.tesis.spazia.reporting;

import java.time.LocalDate;
import java.util.UUID;

/**
 * Reporte listo para enviar (F-05, FE-73). Se publica en la misma transacción que marca el reporte como listo, así el registro de
 * publicaciones deja la marca durable antes del envío; {@code downloadPath} es la ruta autenticada que firma la descarga, nunca la URL
 * firmada. {@code origin} es {@code user} o {@code task} y {@code taskRunId} identifica la ventana programada (nulo a pedido).
 */
public record ReportReady(UUID spaceId, UUID reportId, String kind, LocalDate periodStart, LocalDate periodEnd, String format,
                          String origin, UUID taskRunId, String downloadPath) {
}
