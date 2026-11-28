package pe.edu.pucp.tesis.spazia.assistant.internal.tools;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Component;
import pe.edu.pucp.tesis.spazia.booking.api.query.BookingQuery;
import pe.edu.pucp.tesis.spazia.telemetry.ReadingsView.Minute;

/** Implementación de T-01 a T-16 y T-18 sobre los servicios de cada módulo (FE-74, SPEC-019 R2). */
@Component
class ToolRunners {

    /** Rango máximo de las consultas sobre minutos, para acotar costo y tamaño. */
    private static final int MAX_DAYS = 31;

    private final ModuleQueries q;

    ToolRunners(ModuleQueries q) {
        this.q = q;
    }

    private record Range(Instant from, Instant to) {
    }

    Map<String, Object> run(String tool, Map<String, Object> in, UUID userId, String role) {
        if (tool.equals("get_current_conditions")) {
            List<Object> items = new ArrayList<>();
            ((List<?>) in.get("space_ids")).forEach(id -> q.live().current(UUID.fromString((String) id)).ifPresent(items::add));
            return Map.of("items", items);
        }
        if (tool.equals("list_my_reservations")) {
            ZoneId lima = ZoneId.of("America/Lima");
            return Map.of("reservations", q.booking().myReservations(userId, day(in, "from").atStartOfDay(lima).toInstant(),
                    day(in, "to").plusDays(1).atStartOfDay(lima).toInstant()));
        }
        UUID space = UUID.fromString((String) in.get("space_id"));
        ZoneId zone = q.spaces().timezone(space);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("space_id", space.toString());
        switch (tool) {
            case "get_recommendations" -> out.put("recommendations", q.recommendations().current(space));
            case "get_availability" -> {
                out.put("date", in.get("date"));
                out.put("slots", q.booking().availability(space, day(in, "date")).stream().map(s -> Map.of("start", s.start().toString(),
                        "end", s.end().toString(), "state", s.state())).toList());
            }
            case "best_time_window" -> bestWindow(out, space, day(in, "date"), ((Number) in.get("duration_minutes")).intValue(), zone);
            case "peak_hours" -> {
                Range r = range(in, zone, 366);
                out.put("peaks", q.occupancy().peakHours(space, r.from(), r.to(), zone).stream().map(p -> Map.of("weekday", p.weekday(),
                        "hour", p.hour(), "mean_occupancy", p.meanOccupancy(), "n", p.n())).toList());
            }
            case "list_events_and_closures" -> {
                Range r = range(in, zone, 366);
                out.put("events", q.booking().events(space, r.from(), r.to(), role.equals("user")));
                out.put("closures", q.booking().closures(space, r.from(), r.to()));
            }
            case "summarize_variable" -> {
                Range r = range(in, zone, MAX_DAYS);
                String variable = (String) in.get("variable");
                out.put("variable", variable);
                out.put("from", r.from().toString());
                out.put("to", r.to().toString());
                out.putAll(SeriesTools.summary(minutes(space, variable, r)));
            }
            case "find_intervals" -> {
                String variable = (String) in.get("variable");
                out.put("variable", variable);
                out.put("intervals", SeriesTools.intervals(minutes(space, variable, range(in, zone, MAX_DAYS)),
                        "above".equals(in.get("operator")), ((Number) in.get("threshold")).doubleValue(),
                        in.get("min_duration_minutes") instanceof Number n ? n.intValue() : 10));
            }
            case "compare_periods" -> compare(out, space, in, zone);
            case "hourly_profile" -> {
                String variable = (String) in.get("variable");
                out.put("variable", variable);
                out.put("hours", SeriesTools.hourly(minutes(space, variable, range(in, zone, MAX_DAYS)), zone,
                        (String) in.getOrDefault("day_type", "all")));
            }
            case "get_indicator" -> {
                Range r = range(in, zone, 366);
                String code = (String) in.get("indicator_code");
                out.put("indicators", q.reporting().indicator(space, code, r.from(), r.to()));
            }
            case "list_alerts" -> {
                Range r = in.containsKey("from") && in.containsKey("to") ? range(in, zone, 366)
                        : new Range(Instant.now().minusSeconds(7 * 86400L), Instant.now().plusSeconds(60));
                out.put("alerts", q.alerts().alerts(space, r.from(), r.to(), (String) in.get("state")));
            }
            case "reservation_stats" -> {
                Range r = range(in, zone, 366);
                String code = (String) in.get("indicator_code");
                out.put("group_by", "day");
                out.put("groups", q.reporting().indicator(space, code, r.from(), r.to()).stream()
                        .map(v -> Map.of("key", v.get("day"), "indicators", List.of(v))).toList());
            }
            case "data_quality" -> out.putAll(q.reporting().dataQuality(space, range(in, zone, 366).from()));
            case "node_status" -> out.put("nodes", q.nodes().nodes(space));
            case "relate_variables" -> {
                Range r = range(in, zone, MAX_DAYS);
                String x = (String) in.get("variable_x");
                String y = (String) in.get("variable_y");
                out.put("variables", List.of(x, y));
                out.putAll(SeriesTools.spearman(minutes(space, x, r), minutes(space, y, r)));
            }
            default -> throw new IllegalArgumentException("herramienta sin implementación");
        }
        return out;
    }

    private void compare(Map<String, Object> out, UUID space, Map<String, Object> in, ZoneId zone) {
        String variable = (String) in.get("variable");
        out.put("variable", variable);
        Double[] means = new Double[2];
        int i = 0;
        for (String key : List.of("period_a", "period_b")) {
            @SuppressWarnings("unchecked")
            Map<String, Object> period = (Map<String, Object>) in.get(key);
            Range r = range(period, zone, MAX_DAYS);
            double[] v = SeriesTools.values(minutes(space, variable, r));
            means[i] = v.length == 0 ? null : SeriesTools.round(SeriesTools.mean(v));
            Map<String, Object> side = new LinkedHashMap<>();
            side.put("from", period.get("from"));
            side.put("to", period.get("to"));
            side.put("mean", means[i]);
            side.put("n", v.length);
            out.put(i++ == 0 ? "a" : "b", side);
        }
        boolean both = means[0] != null && means[1] != null;
        out.put("diff_abs", both ? SeriesTools.round(means[1] - means[0]) : null);
        out.put("diff_rel", both && means[0] != 0 ? SeriesTools.round((means[1] - means[0]) / Math.abs(means[0])) : null);
    }

    /** Ventana libre más larga que la duración pedida con el menor índice UV esperado (perfil de 28 días). */
    private void bestWindow(Map<String, Object> out, UUID space, LocalDate date, int minutes, ZoneId zone) {
        List<BookingQuery.Slot> slots = q.booking().availability(space, date);
        var uv = q.readings().hourlyProfile(space, "uv_index", zone, Instant.now().minusSeconds(28 * 86400L)).meanByHour();
        Map<String, Object> best = null;
        double bestScore = Double.MAX_VALUE;
        for (int i = 0; i < slots.size(); i++) {
            Instant start = slots.get(i).start();
            Instant end = start.plusSeconds(minutes * 60L);
            if (start.isBefore(Instant.now()) || !free(slots, i, end)) {
                continue;
            }
            Object expected = ((Map<?, ?>) uv).get(start.atZone(zone).getHour());
            double score = expected instanceof Number n ? n.doubleValue() : 20;
            if (score < bestScore) {
                bestScore = score;
                best = new LinkedHashMap<>();
                best.put("start", start.toString());
                best.put("end", end.toString());
                best.put("expected_severity", expected == null ? null : score >= 8 ? "high" : score >= 3 ? "moderate" : "low");
            }
        }
        out.put("date", date.toString());
        out.put("window", best);
        List<Map<String, Object>> why = new ArrayList<>();
        why.add(Map.of("factor", "availability", "value", best == null ? "sin franjas libres" : "franja libre", "source", "reservas"));
        if (best != null && best.get("expected_severity") != null) {
            why.add(Map.of("factor", "uv_profile", "value", SeriesTools.round(bestScore), "source", "perfil de 28 días"));
        }
        out.put("justification", why);
    }

    private static boolean free(List<BookingQuery.Slot> slots, int from, Instant end) {
        for (int i = from; i < slots.size(); i++) {
            if (!slots.get(i).state().equals("free")) {
                return false;
            }
            if (!slots.get(i).end().isBefore(end)) {
                return true;
            }
        }
        return false;
    }

    private List<Minute> minutes(UUID space, String variable, Range r) {
        return q.readings().minutes(space, variable, r.from(), r.to());
    }

    private static Range range(Map<String, Object> in, ZoneId zone, int maxDays) {
        LocalDate from = day(in, "from");
        LocalDate to = day(in, "to");
        if (to.isBefore(from) || from.plusDays(maxDays).isBefore(to)) {
            throw new IllegalArgumentException("rango no válido");
        }
        return new Range(from.atStartOfDay(zone).toInstant(), to.plusDays(1).atStartOfDay(zone).toInstant());
    }

    private static LocalDate day(Map<String, Object> in, String key) {
        return LocalDate.parse((String) in.get(key));
    }
}
