package pe.edu.pucp.tesis.spazia.scheduling.internal;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import org.springframework.scheduling.support.CronExpression;

/**
 * Cálculo de ventanas de una tarea (D-16, SD-09, RF-18): expresión periódica de cinco campos (minuto, hora, día, mes, día de semana)
 * o macro ({@code @daily}, {@code @weekly}…), evaluada en la zona de la tarea (por defecto America/Lima), o una fecha fija.
 */
final class TaskSchedule {

    static final ZoneId DEFAULT_ZONE = ZoneId.of("America/Lima");

    private TaskSchedule() {
    }

    /** Expresión de Spring (seis campos) a partir de la del contrato; lanza {@link IllegalArgumentException} si no es válida. */
    static CronExpression parse(String expr) {
        String trimmed = expr == null ? "" : expr.trim();
        if (trimmed.startsWith("@")) {
            return CronExpression.parse(trimmed);
        }
        if (trimmed.split("\\s+").length != 5) {
            throw new IllegalArgumentException("La expresión debe tener cinco campos.");
        }
        return CronExpression.parse("0 " + trimmed);
    }

    /** Primera ventana estrictamente posterior a {@code after} en la zona indicada. */
    static Instant nextAfter(String expr, ZoneId zone, Instant after) {
        ZonedDateTime next = parse(expr).next(after.atZone(zone));
        if (next == null) {
            throw new IllegalArgumentException("La expresión no vuelve a ocurrir.");
        }
        return next.toInstant();
    }

    /** Menor separación entre las próximas ventanas; protege la instancia de expresiones demasiado frecuentes. */
    static Duration shortestGap(String expr, ZoneId zone, Instant from) {
        CronExpression cron = parse(expr);
        ZonedDateTime current = cron.next(from.atZone(zone));
        Duration shortest = Duration.ofDays(3650);
        for (int i = 0; current != null && i < 24; i++) {
            ZonedDateTime following = cron.next(current);
            if (following == null) {
                break;
            }
            Duration gap = Duration.between(current, following);
            shortest = gap.compareTo(shortest) < 0 ? gap : shortest;
            current = following;
        }
        return shortest;
    }
}
