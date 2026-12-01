package pe.edu.pucp.tesis.spazia.recommendation.internal;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Component;
import pe.edu.pucp.tesis.spazia.booking.CurrentCondition;
import pe.edu.pucp.tesis.spazia.booking.ExpectedCondition;
import pe.edu.pucp.tesis.spazia.booking.ExpectedConditionSource;
import pe.edu.pucp.tesis.spazia.shared.LiveStateSource;
import pe.edu.pucp.tesis.spazia.space.SpaceDirectory;
import pe.edu.pucp.tesis.spazia.space.SpaceWeatherQuery;
import pe.edu.pucp.tesis.spazia.telemetry.ComfortIndex;
import pe.edu.pucp.tesis.spazia.telemetry.ComfortIndex.Level;
import pe.edu.pucp.tesis.spazia.telemetry.ReadingsView;

/**
 * Condición esperada de una franja a partir del perfil horario histórico (FE-01, NE-04), por variable y combinada (CAMBIO-021). Cada
 * variable exige sus propias cuatro semanas (28 días con dato); con menos responde «datos insuficientes» y nunca inventa un nivel.
 * Solo se consideran las variables habilitadas del espacio, y un espacio cerrado no informa índice UV.
 */
@Component
class HourlyExpectedCondition implements ExpectedConditionSource {

    static final int MIN_DAYS = 28;
    private static final int WINDOW_DAYS = 90;
    private static final String UV = "uv_index";
    private static final String TEMPERATURE = "temperature";
    private static final String HUMIDITY = "relative_humidity";

    private final ReadingsView readings;
    private final SpaceDirectory spaces;
    private final SpaceWeatherQuery weather;
    private final LiveStateSource live;
    private final Clock clock;

    HourlyExpectedCondition(ReadingsView readings, SpaceDirectory spaces, SpaceWeatherQuery weather, LiveStateSource live,
                            Clock clock) {
        this.readings = readings;
        this.spaces = spaces;
        this.weather = weather;
        this.live = live;
        this.clock = clock;
    }

    @Override
    public ExpectedCondition expected(UUID spaceId, Instant startsAt, Instant endsAt) {
        ZoneId zone = spaces.timezone(spaceId);
        Instant since = clock.instant().minus(Duration.ofDays(WINDOW_DAYS));
        List<String> codes = codes(spaceId);
        List<ReadingsView.HourlyProfile> profiles = codes.stream()
                .map(code -> readings.hourlyProfile(spaceId, code, zone, since)).toList();
        List<ExpectedCondition.Variable> variables = new ArrayList<>();
        for (int i = 0; i < codes.size(); i++) {
            Double value = null;
            if (profiles.get(i).daysOfData() >= MIN_DAYS) {
                for (Instant t = startsAt; t.isBefore(endsAt); t = t.plus(Duration.ofHours(1))) {
                    value = worse(codes.get(i), value, profiles.get(i).meanByHour().get(t.atZone(zone).getHour()));
                }
            }
            String code = codes.get(i);
            variables.add(new ExpectedCondition.Variable(code, value, level(code, value), category(code, value),
                    value == null ? "insufficient_data" : "hourly_profile"));
        }
        Level worst = null;
        for (Instant t = startsAt; t.isBefore(endsAt); t = t.plus(Duration.ofHours(1))) {
            int hour = t.atZone(zone).getHour();
            var r = ComfortIndex.compute(mean(codes, profiles, UV, hour), mean(codes, profiles, TEMPERATURE, hour),
                    mean(codes, profiles, HUMIDITY, hour), null);
            if (r.level() != null && (worst == null || r.level().ordinal() > worst.ordinal())) {
                worst = r.level();
            }
        }
        if (worst == null) {
            return new ExpectedCondition(null, "insufficient_data", null, variables);
        }
        int days = 0;
        for (int i = 0; i < codes.size(); i++) {
            if (!HUMIDITY.equals(codes.get(i)) && profiles.get(i).daysOfData() >= MIN_DAYS) {
                days = Math.max(days, profiles.get(i).daysOfData());
            }
        }
        return new ExpectedCondition(worst.code(), "hourly_profile", days / 7, variables);
    }

    /** La misma vigencia que las condiciones actuales (las del mapa): una variable vencida llega sin valor. */
    @Override
    public List<CurrentCondition> current(UUID spaceId) {
        Map<String, Object> state = live.current(spaceId).orElse(Map.of());
        List<?> measured = state.get("variables") instanceof List<?> list ? list : List.of();
        List<CurrentCondition> out = new ArrayList<>();
        for (String code : codes(spaceId)) {
            Double value = null;
            Instant ts = null;
            for (Object item : measured) {
                if (item instanceof Map<?, ?> v && code.equals(v.get("code")) && v.get("value") instanceof Number n
                        && !Boolean.TRUE.equals(v.get("stale"))) {
                    value = n.doubleValue();
                    ts = v.get("ts") == null ? null : Instant.parse(v.get("ts").toString());
                }
            }
            out.add(new CurrentCondition(code, value, level(code, value), category(code, value), ts));
        }
        return out;
    }

    private List<String> codes(UUID spaceId) {
        Set<String> enabled = spaces.enabledVariables(spaceId).keySet();
        boolean closed = weather.weather(spaceId).closedEnclosure();
        return List.of(UV, TEMPERATURE, HUMIDITY).stream().filter(enabled::contains)
                .filter(code -> !(closed && UV.equals(code))).toList();
    }

    /** Media de la hora de una variable con historial suficiente; nulo si falta, para que no entre en el nivel combinado. */
    private static Double mean(List<String> codes, List<ReadingsView.HourlyProfile> profiles, String code, int hour) {
        int i = codes.indexOf(code);
        return i < 0 || profiles.get(i).daysOfData() < MIN_DAYS ? null : profiles.get(i).meanByHour().get(hour);
    }

    /** El valor menos favorable: el mayor en UV y temperatura; en humedad, el más alejado de la mitad de la escala. */
    private static Double worse(String code, Double current, Double candidate) {
        if (candidate == null || current == null) {
            return candidate == null ? current : candidate;
        }
        boolean replace = HUMIDITY.equals(code) ? Math.abs(candidate - 50) > Math.abs(current - 50) : candidate > current;
        return replace ? candidate : current;
    }

    private static String level(String code, Double value) {
        if (value == null) {
            return null;
        }
        return switch (code) {
            case UV -> ComfortIndex.compute(value, null, null, null).uvLevel().code();
            case TEMPERATURE -> ComfortIndex.compute(null, value, null, null).heatLevel().code();
            default -> "comfortable".equals(category(code, value)) ? Level.LOW.code() : Level.MODERATE.code();
        };
    }

    /** Bandas de humedad del mapa (DPR-136). */
    private static String category(String code, Double value) {
        if (value == null || !HUMIDITY.equals(code)) {
            return null;
        }
        return value < 30 ? "dry" : value < 70 ? "comfortable" : "humid";
    }
}
