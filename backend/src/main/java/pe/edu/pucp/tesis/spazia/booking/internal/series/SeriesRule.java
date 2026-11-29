package pe.edu.pucp.tesis.spazia.booking.internal.series;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import pe.edu.pucp.tesis.spazia.booking.internal.BookingException;

/**
 * Regla semanal de una reserva recurrente en hora local de {@code America/Lima} (SPEC-025 R5, SD-18): días ISO, cada
 * {@code intervalWeeks} semanas contadas desde la semana de {@code firstDate}, hasta 182 días y 26 ocurrencias.
 */
record SeriesRule(Set<Integer> byWeekday, int intervalWeeks, LocalTime startTime, int durationMinutes, LocalDate firstDate,
                  LocalDate untilDate, Integer partySize) {

    static final ZoneId ZONE = ZoneId.of("America/Lima");
    static final int MAX_DAYS = 182;
    static final int MAX_OCCURRENCES = 26;

    /** Fechas de la regla en orden; 400 {@code series_too_long} si excede el periodo o el número de ocurrencias. */
    List<LocalDate> dates() {
        if (ChronoUnit.DAYS.between(firstDate, untilDate) > MAX_DAYS) {
            throw tooLong();
        }
        LocalDate firstWeek = firstDate.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
        List<LocalDate> out = new ArrayList<>();
        for (LocalDate d = firstDate; !d.isAfter(untilDate); d = d.plusDays(1)) {
            long week = ChronoUnit.WEEKS.between(firstWeek, d);
            if (byWeekday.contains(d.getDayOfWeek().getValue()) && week % intervalWeeks == 0) {
                out.add(d);
            }
        }
        if (out.size() > MAX_OCCURRENCES) {
            throw tooLong();
        }
        return out;
    }

    Instant startsAt(LocalDate date) {
        return date.atTime(startTime).atZone(ZONE).toInstant();
    }

    private static BookingException tooLong() {
        return new BookingException(400, "series_too_long",
                "Una reserva recurrente puede abarcar hasta " + MAX_DAYS + " días y " + MAX_OCCURRENCES + " fechas.");
    }
}
