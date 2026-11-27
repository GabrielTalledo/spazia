package pe.edu.pucp.tesis.spazia.reporting.internal.indicators;

import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import pe.edu.pucp.tesis.spazia.shared.Cursor;

/**
 * Estadísticas de reservas iguales al registro (FE-111) y reserva frente a uso medido (FE-12): los conteos salen de
 * {@code reservation} sin muestreo y la ocupación de la franja, de la suma de zonas por minuto. Sin medición, nulo (INV-03).
 */
@Service
public class ReservationReportService {

    public static final List<String> STATES = List.of("confirmed", "cancelled", "no_show", "released", "completed");

    public record Booking(UUID id, Instant start, Instant end, String status, Integer partySize) {
    }

    public record Usage(Booking booking, Double p50, Double max, double coverage) {
    }

    public record Week(LocalDate weekStart, double reservedHours, Double usedHours, int noShowCount, Double occupancyP50) {
    }

    private final JdbcClient jdbc;

    ReservationReportService(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Reservas que empiezan en {@code [from, to)}; con {@code userId}, solo las de esa persona. */
    public List<Booking> bookings(UUID space, Instant from, Instant to, UUID userId) {
        return jdbc.sql("""
                        SELECT reservation_id, starts_at, ends_at, status, party_size FROM reservation
                        WHERE space_id = ? AND starts_at >= ? AND starts_at < ? AND (?::uuid IS NULL OR app_user_id = ?::uuid)
                        ORDER BY starts_at, reservation_id
                        """)
                .param(space).param(IndicatorSources.utc(from)).param(IndicatorSources.utc(to)).param(userId).param(userId)
                .query((rs, i) -> new Booking(rs.getObject(1, UUID.class), IndicatorSources.instant(rs, 2), IndicatorSources.instant(rs, 3),
                        rs.getString(4), (Integer) rs.getObject(5)))
                .list();
    }

    public static Map<String, Integer> byState(List<Booking> bookings) {
        Map<String, Integer> out = new LinkedHashMap<>();
        STATES.forEach(s -> out.put(s, 0));
        bookings.forEach(b -> out.merge(b.status(), 1, Integer::sum));
        return out;
    }

    /** Conteo por día de semana local (1 = lunes) con los siete días presentes. */
    public static Map<Integer, Integer> byWeekday(List<Booking> bookings, ZoneId zone) {
        Map<Integer, Integer> out = new TreeMap<>();
        for (int d = 1; d <= 7; d++) {
            out.put(d, 0);
        }
        bookings.forEach(b -> out.merge(b.start().atZone(zone).getDayOfWeek().getValue(), 1, Integer::sum));
        return out;
    }

    /** Página de reserva frente a uso (sin canceladas), ordenada por inicio e identificador. */
    public List<Usage> usage(UUID space, Instant from, Instant to, Cursor after, int limit) {
        List<Booking> page = jdbc.sql("""
                        SELECT reservation_id, starts_at, ends_at, status, party_size FROM reservation
                        WHERE space_id = ? AND starts_at >= ? AND starts_at < ? AND status <> 'cancelled'
                          AND (?::timestamptz IS NULL OR (starts_at, reservation_id) > (?::timestamptz, ?::uuid))
                        ORDER BY starts_at, reservation_id LIMIT ?
                        """)
                .param(space).param(IndicatorSources.utc(from)).param(IndicatorSources.utc(to))
                .param(after == null ? null : IndicatorSources.utc(after.ts())).param(after == null ? null : IndicatorSources.utc(after.ts()))
                .param(after == null ? null : after.id()).param(limit)
                .query((rs, i) -> new Booking(rs.getObject(1, UUID.class), IndicatorSources.instant(rs, 2), IndicatorSources.instant(rs, 3),
                        rs.getString(4), (Integer) rs.getObject(5)))
                .list();
        return page.stream().map(b -> measure(space, b)).toList();
    }

    Usage measure(UUID space, Booking b) {
        List<Double> totals = IndicatorSources.occupancyMinutes(jdbc, space, b.start(), b.end()).values().stream()
                .map(DayInputs.Occupancy::total).toList();
        long minutes = Math.max(1, Duration.between(b.start(), b.end()).toMinutes());
        Double max = totals.stream().max(Double::compare).orElse(null);
        return new Usage(b, Stats.median(totals), max, Math.min(1, (double) totals.size() / minutes));
    }

    /** Una fila por semana ISO local que toca el rango, con ceros si no hubo reservas; horas usadas nulas sin medición. */
    public List<Week> weekly(UUID space, Instant from, Instant to, ZoneId zone) {
        Map<LocalDate, List<Booking>> weeks = new TreeMap<>();
        for (LocalDate d : Ranges.days(from, to, zone)) {
            weeks.putIfAbsent(d.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)), new ArrayList<>());
        }
        bookings(space, from, to, null).stream().filter(b -> !"cancelled".equals(b.status()))
                .forEach(b -> weeks.get(b.start().atZone(zone).toLocalDate().with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))).add(b));
        List<Week> out = new ArrayList<>();
        weeks.forEach((start, list) -> out.add(week(space, start, list)));
        return out;
    }

    private Week week(UUID space, LocalDate start, List<Booking> list) {
        double reserved = list.stream().mapToDouble(b -> Duration.between(b.start(), b.end()).toMinutes()).sum() / 60;
        List<Double> all = new ArrayList<>();
        for (Booking b : list) {
            all.addAll(IndicatorSources.occupancyMinutes(jdbc, space, b.start(), b.end()).values().stream()
                    .map(DayInputs.Occupancy::total).toList());
        }
        Double used = all.isEmpty() ? null : all.stream().filter(v -> v > 0).count() / 60.0;
        int noShow = (int) list.stream().filter(b -> "no_show".equals(b.status())).count();
        return new Week(start, reserved, used, noShow, Stats.median(all));
    }
}
