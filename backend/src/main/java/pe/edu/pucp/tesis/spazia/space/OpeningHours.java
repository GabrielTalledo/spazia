package pe.edu.pucp.tesis.spazia.space;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Map;

/**
 * Horario de apertura del espacio (data-model §3.1, LOTE-F1-05): intervalos {@code ["HH:MM","HH:MM"]} por día de la semana en hora
 * local del espacio; un mapa vacío significa siempre cerrado. Define si el periodo de publicación del nodo es de 60 s o de 300 s.
 */
public record OpeningHours(Map<DayOfWeek, List<Interval>> days) {

    /** Intervalo semiabierto {@code [from, to)}; {@code to} = 24:00 se guarda como {@link LocalTime#MAX}. */
    public record Interval(LocalTime from, LocalTime to) {
    }

    public boolean isOpen(Instant instant, ZoneId zone) {
        ZonedDateTime local = instant.atZone(zone);
        LocalTime t = local.toLocalTime();
        return days.getOrDefault(local.getDayOfWeek(), List.of()).stream()
                .anyMatch(i -> !t.isBefore(i.from()) && (t.isBefore(i.to()) || i.to().equals(LocalTime.MAX)));
    }
}
