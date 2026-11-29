package pe.edu.pucp.tesis.spazia.reporting.internal.forecast;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.IntStream;
import pe.edu.pucp.tesis.spazia.reporting.internal.indicators.Stats;

/**
 * Perfil histórico por día de semana y hora (SPEC-028 R4 y R5, FE-77, D-31): mediana de los mismos día y hora en las 8 semanas previas,
 * sin aprendizaje automático. Con poca historia no hay valores, solo la cuenta de días y semanas disponibles (INV-03).
 * Decisión: el IUV de cada hora es el máximo horario de {@code reading_hour}, como el medido de la comparación (R6), para que la vista
 * compare el mismo agregado y oriente la protección por el pico; la ocupación sigue con la media horaria (personas presentes).
 */
final class Forecasting {

    static final int WINDOW_DAYS = 56;
    static final int MIN_DAYS = 28;
    static final int MIN_WEEKDAY_SAMPLES = 4;

    /** Valor de una hora ya cerrada: media de ocupación o máximo del IUV. */
    record Sample(Instant hour, double value) {
    }

    record Point(int hour, Double occupancy, String level, Double uvIndex) {
    }

    record Result(boolean available, int daysWithData, int weekdaySamples, List<Point> points) {
    }

    /** Capacidad y umbrales del espacio para el nivel de ocupación. */
    record Levels(int capacity, double low, double high) {

        String of(Double people) {
            if (people == null || capacity <= 0) {
                return null;
            }
            double ratio = people / capacity;
            return ratio >= high ? "high" : ratio >= low ? "medium" : "low";
        }
    }

    private Forecasting() {
    }

    /** {@code occupancy} y {@code uv} deben venir ya limitados a la ventana previa. */
    static Result build(LocalDate date, ZoneId zone, List<Sample> occupancy, List<Sample> uv, Levels levels) {
        Set<LocalDate> days = new HashSet<>();
        occupancy.forEach(s -> days.add(LocalDate.ofInstant(s.hour(), zone)));
        uv.forEach(s -> days.add(LocalDate.ofInstant(s.hour(), zone)));
        int weekdaySamples = (int) days.stream().filter(d -> d.getDayOfWeek() == date.getDayOfWeek()).count();
        if (days.size() < MIN_DAYS || weekdaySamples < MIN_WEEKDAY_SAMPLES) {
            return new Result(false, days.size(), weekdaySamples, List.of());
        }
        Map<Integer, List<Double>> people = byHour(date, zone, occupancy);
        Map<Integer, List<Double>> radiation = byHour(date, zone, uv);
        List<Point> points = IntStream.range(0, 24).mapToObj(h -> {
            Double p = median(people.get(h));
            return new Point(h, p, levels.of(p), median(radiation.get(h)));
        }).toList();
        return new Result(true, days.size(), weekdaySamples, points);
    }

    private static Map<Integer, List<Double>> byHour(LocalDate date, ZoneId zone, List<Sample> samples) {
        Map<Integer, List<Double>> out = new java.util.HashMap<>();
        for (Sample s : samples) {
            ZonedDateTime local = s.hour().atZone(zone);
            if (local.getDayOfWeek() == date.getDayOfWeek()) {
                out.computeIfAbsent(local.getHour(), k -> new ArrayList<>()).add(s.value());
            }
        }
        return out;
    }

    private static Double median(List<Double> values) {
        Double p = values == null ? null : Stats.percentile(values, 0.5);
        return p == null ? null : Math.round(p * 10) / 10.0;
    }
}
