package pe.edu.pucp.tesis.spazia.reporting.internal.indicators;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import pe.edu.pucp.tesis.spazia.reporting.internal.indicators.DayInputs.Minute;
import pe.edu.pucp.tesis.spazia.reporting.internal.indicators.DayInputs.Occupancy;
import pe.edu.pucp.tesis.spazia.reporting.internal.indicators.DayInputs.Reservation;

/**
 * Cálculo puro de los indicadores diarios del catálogo (RF-15, CP-09): cada cifra sale solo de lo medido o registrado en
 * {@link DayInputs}; sin dato el valor es nulo (INV-03) y la completitud dice qué fracción del horario activo tuvo dato. Los
 * indicadores de registro (reservas, cierres, alertas) tienen completitud 1, porque el registro es completo por construcción.
 */
public final class DailyIndicators {

    /** Valor diario y su completitud en [0, 1]. */
    public record Value(Double value, double completeness) {
    }

    static final double UV_HIGH = 6.0;
    static final double UV_VERY_HIGH = 8.0;
    private static final long HEARTBEAT_WINDOW_MIN = 10;

    private DailyIndicators() {
    }

    public static Map<String, Value> compute(DayInputs in) {
        List<Instant> elapsed = minutes(in.start(), in.until());
        List<Instant> active = elapsed.stream().filter(in.active()).toList();
        Map<Instant, Minute> uv = in.env().getOrDefault("uv_index", Map.of());
        Map<Instant, Minute> temp = in.env().getOrDefault("temperature", Map.of());
        Map<Instant, Occupancy> occ = in.occupancy();
        double cUv = coverage(active, uv);
        double cOcc = coverage(active, occ);
        Map<String, Value> out = new LinkedHashMap<>();
        out.put("IND-01", new Value(uv.values().stream().map(Minute::max).max(Double::compare).orElse(null), cUv));
        List<Double> uvActive = active.stream().filter(uv::containsKey).map(t -> uv.get(t).mean()).toList();
        out.put("IND-02", new Value(uvActive.isEmpty() ? null : (double) uvActive.stream().filter(v -> v >= UV_HIGH).count(), cUv));
        out.put("IND-03", new Value(Stats.mean(temp.values().stream().map(Minute::mean).toList()), coverage(active, temp)));
        Double meanOcc = Stats.mean(active.stream().filter(occ::containsKey).map(t -> occ.get(t).total()).toList());
        out.put("IND-06", new Value(meanOcc, cOcc));
        out.put("IND-07", new Value(meanOcc == null || in.capacity() <= 0 ? null : 100.0 * meanOcc / in.capacity(), cOcc));
        out.put("IND-08", new Value(occ.isEmpty() ? null : (double) occ.values().stream().filter(Occupancy::high).count(), cOcc));
        out.put("IND-09", new Value(peakHour(in), cOcc));
        out.put("IND-10", new Value(freeShare(in, active), cOcc));
        exposure(in, active, uv, occ, out);
        reservations(in, active, out);
        alerts(in, out);
        quality(in, active, out);
        // INV-03: sin cobertura (completitud 0) no hay valor, ni siquiera cero. IND-22 e IND-24 miden la cobertura:
        // su 0 % es una medida real (un día caído) y su nulidad ya la decide quality() (sin nodo o sin minutos esperados).
        out.replaceAll((code, v) -> !isCoverageMeasure(code) && v.completeness() <= 0 ? new Value(null, 0) : v);
        return out;
    }

    /** IND-22 e IND-24 tienen la cobertura como medida (02 §6), no como condición de validez. */
    public static boolean isCoverageMeasure(String code) {
        return "IND-22".equals(code) || "IND-24".equals(code);
    }

    private static List<Instant> minutes(Instant from, Instant to) {
        List<Instant> out = new ArrayList<>();
        for (Instant t = from; t.isBefore(to); t = t.plus(1, ChronoUnit.MINUTES)) {
            out.add(t);
        }
        return out;
    }

    private static double coverage(List<Instant> active, Map<Instant, ?> data) {
        return active.isEmpty() ? 0 : (double) active.stream().filter(data::containsKey).count() / active.size();
    }

    /** Hora local con la mayor ocupación media; ante un empate, la más temprana. */
    private static Double peakHour(DayInputs in) {
        Map<Integer, List<Double>> byHour = new HashMap<>();
        in.occupancy().forEach((t, o) -> byHour.computeIfAbsent(t.atZone(in.zone()).getHour(), h -> new ArrayList<>()).add(o.total()));
        Integer best = null;
        double bestMean = Double.NEGATIVE_INFINITY;
        for (int h = 0; h < 24; h++) {
            Double m = byHour.containsKey(h) ? Stats.mean(byHour.get(h)) : null;
            if (m != null && m > bestMean) {
                bestMean = m;
                best = h;
            }
        }
        return best == null ? null : best.doubleValue();
    }

    private static boolean reserved(DayInputs in, Instant t) {
        return in.reservations().stream().anyMatch(r -> !r.cancelled() && !t.isBefore(r.start()) && t.isBefore(r.end()));
    }

    private static Double freeShare(DayInputs in, List<Instant> active) {
        List<Instant> busy = active.stream().filter(t -> in.occupancy().containsKey(t) && in.occupancy().get(t).total() > 0).toList();
        return busy.isEmpty() ? null : 100.0 * busy.stream().filter(t -> !reserved(in, t)).count() / busy.size();
    }

    private static void exposure(DayInputs in, List<Instant> active, Map<Instant, Minute> uv, Map<Instant, Occupancy> occ,
                                 Map<String, Value> out) {
        List<Instant> paired = minutes(in.start(), in.until()).stream().filter(t -> uv.containsKey(t) && occ.containsKey(t)).toList();
        java.util.Set<Instant> pairedSet = new java.util.HashSet<>(paired);
        double cPaired = active.isEmpty() ? 0 : (double) active.stream().filter(pairedSet::contains).count() / active.size();
        List<Instant> strong = paired.stream().filter(t -> uv.get(t).mean() >= UV_VERY_HIGH).toList();
        out.put("IND-11", new Value(paired.isEmpty() ? null
                : (double) strong.stream().filter(t -> occ.get(t).total() > 0).count(), cPaired));
        out.put("IND-12", new Value(Stats.mean(strong.stream().map(t -> occ.get(t).total()).toList()), cPaired));
        out.put("IND-30", new Value(Stats.spearman(paired.stream().map(t -> uv.get(t).mean()).toList(),
                paired.stream().map(t -> occ.get(t).total()).toList()), cPaired));
    }

    private static void reservations(DayInputs in, List<Instant> active, Map<String, Value> out) {
        List<Instant> dayActive = minutes(in.start(), in.end()).stream().filter(in.active()).toList();
        long reservedMinutes = dayActive.stream().filter(t -> reserved(in, t)).count();
        out.put("IND-13", new Value(dayActive.isEmpty() ? null : 100.0 * reservedMinutes / dayActive.size(), 1));
        List<Reservation> all = in.reservations();
        out.put("IND-14", new Value(all.isEmpty() ? null : 100.0 * all.stream().filter(Reservation::cancelled).count() / all.size(), 1));
        out.put("IND-15", new Value(noShowRate(in), coverage(active, in.occupancy())));
        double closedHours = in.closures().stream().mapToDouble(c -> overlapMinutes(c.start(), c.end(), in.start(), in.end())).sum() / 60;
        out.put("IND-16", new Value(closedHours, 1));
        Map<java.util.UUID, Integer> perUser = new HashMap<>();
        all.stream().filter(r -> !r.cancelled()).forEach(r -> perUser.merge(r.userId(), 1, Integer::sum));
        out.put("IND-17", new Value(Stats.median(perUser.values()), 1));
    }

    /** Reservas terminadas con al menos la mitad de la franja medida; inasistencia si la mediana de personas es menor que 1. */
    private static Double noShowRate(DayInputs in) {
        int eligible = 0;
        int noShow = 0;
        for (Reservation r : in.reservations()) {
            if (r.cancelled() || r.end().isAfter(in.until())) {
                continue;
            }
            List<Instant> span = minutes(r.start().isBefore(in.start()) ? in.start() : r.start(), r.end().isAfter(in.end()) ? in.end() : r.end());
            List<Double> measured = span.stream().filter(in.occupancy()::containsKey).map(t -> in.occupancy().get(t).total()).toList();
            if (span.isEmpty() || measured.size() * 2 < span.size()) {
                continue;
            }
            eligible++;
            if (Stats.median(measured) < 1) {
                noShow++;
            }
        }
        return eligible == 0 ? null : 100.0 * noShow / eligible;
    }

    static double overlapMinutes(Instant aStart, Instant aEnd, Instant bStart, Instant bEnd) {
        Instant s = aStart.isAfter(bStart) ? aStart : bStart;
        Instant e = aEnd.isBefore(bEnd) ? aEnd : bEnd;
        return e.isAfter(s) ? Duration.between(s, e).getSeconds() / 60.0 : 0;
    }

    private static void alerts(DayInputs in, Map<String, Value> out) {
        out.put("IND-19", new Value((double) in.alertsOpened().size(), 1));
        out.put("IND-20", new Value(Stats.median(in.alertsOpened().stream().filter(a -> a.acknowledged() != null)
                .map(a -> Duration.between(a.opened(), a.acknowledged()).getSeconds() / 60.0).toList()), 1));
        out.put("IND-21", new Value(Stats.median(in.alertsClosed().stream()
                .map(a -> Duration.between(a.opened(), a.closed()).getSeconds() / 60.0).toList()), 1));
    }

    private static void quality(DayInputs in, List<Instant> active, Map<String, Value> out) {
        Double completeness = null;
        if (in.envVariables() > 0 && !active.isEmpty()) {
            long withData = in.env().values().stream().mapToLong(m -> active.stream().filter(m::containsKey).count()).sum();
            completeness = Math.min(100.0, 100.0 * withData / ((long) in.envVariables() * active.size()));
        }
        double cEnv = completeness == null ? 0 : completeness / 100;
        out.put("IND-22", new Value(completeness, cEnv));
        out.put("IND-23", new Value(Stats.percentile(in.ingestAgesS(), 0.95), cEnv));
        long windows = (Duration.between(in.start(), in.until()).toMinutes() + HEARTBEAT_WINDOW_MIN - 1) / HEARTBEAT_WINDOW_MIN;
        long withBeat = in.heartbeats().stream()
                .filter(h -> !h.ts().isBefore(in.start()) && h.ts().isBefore(in.until()))
                .map(h -> Duration.between(in.start(), h.ts()).toMinutes() / HEARTBEAT_WINDOW_MIN).distinct().count();
        double cBeat = windows == 0 ? 0 : (double) withBeat / windows;
        out.put("IND-24", new Value(!in.nodeAssigned() || windows == 0 ? null : 100.0 * cBeat, cBeat));
        out.put("IND-25", new Value(in.heartbeats().stream().map(DayInputs.Heartbeat::socTempC).max(Double::compare).orElse(null), cBeat));
        List<Double> ratios = in.heartbeats().stream().map(DayInputs.Heartbeat::validCaptureRatio).filter(java.util.Objects::nonNull)
                .map(r -> 100 * r).toList();
        out.put("IND-26", new Value(Stats.mean(ratios), cBeat));
    }
}
