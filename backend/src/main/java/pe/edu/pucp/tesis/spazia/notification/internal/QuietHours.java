package pe.edu.pucp.tesis.spazia.notification.internal;

import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.Optional;

/**
 * Horario de silencio de una regla de destinatarios (FE-108, DLT-015): de 22:00 a 07:00 en la zona del espacio por defecto, solo para
 * severidad baja y media; la alta nunca se silencia. Durante el silencio el correo espera al fin de la ventana y la plataforma registra
 * el aviso de inmediato (INV-10). Sin estado: el instante llega del reloj inyectado.
 */
final class QuietHours {

    private QuietHours() {
    }

    /** Fin del silencio si {@code now} cae dentro de la ventana {@code [start, end)}; vacío si no hay que esperar. */
    static Optional<Instant> deferUntil(String severity, boolean enabled, LocalTime start, LocalTime end, Instant now, ZoneId zone) {
        if (!enabled || "high".equals(severity) || start.equals(end)) {
            return Optional.empty();
        }
        ZonedDateTime local = now.atZone(zone);
        LocalTime t = local.toLocalTime();
        boolean overnight = start.isAfter(end);
        boolean inside = overnight ? !t.isBefore(start) || t.isBefore(end) : !t.isBefore(start) && t.isBefore(end);
        if (!inside) {
            return Optional.empty();
        }
        ZonedDateTime until = local.with(end).withSecond(0).withNano(0);
        if (!until.isAfter(local)) {
            until = until.plusDays(1);
        }
        return Optional.of(until.toInstant());
    }
}
