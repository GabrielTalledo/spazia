package pe.edu.pucp.tesis.spazia.assistant.internal.visit;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import pe.edu.pucp.tesis.spazia.assistant.api.CurrentNotices;
import pe.edu.pucp.tesis.spazia.assistant.internal.guard.FreeText;
import pe.edu.pucp.tesis.spazia.booking.api.query.BookingQuery;
import pe.edu.pucp.tesis.spazia.shared.LiveStateSource;
import pe.edu.pucp.tesis.spazia.space.SpaceDirectory;
import pe.edu.pucp.tesis.spazia.space.SpaceProfile;
import pe.edu.pucp.tesis.spazia.space.SpaceWeather;
import pe.edu.pucp.tesis.spazia.space.SpaceWeatherQuery;
import pe.edu.pucp.tesis.spazia.telemetry.ComfortIndex;

/**
 * Reúne solo datos públicos del espacio (CAMBIO-019, CAMBIO-020): ocupación y horario, cierres vigentes o próximos, temperatura,
 * humedad e índice UV medidos, pronóstico si está activo y títulos de avisos para todo público (neutralizados). Sin datos de personas.
 * Las mediciones son las de las condiciones vigentes, las mismas del mapa: una vencida llega «sin dato» (INV-03).
 */
@Component
class VisitFactsReader {

    private static final Duration AHEAD = Duration.ofHours(6);

    private final LiveStateSource live;
    private final SpaceDirectory spaces;
    private final SpaceWeatherQuery weather;
    private final BookingQuery booking;
    private final ObjectProvider<CurrentNotices> notices;

    VisitFactsReader(LiveStateSource live, SpaceDirectory spaces, SpaceWeatherQuery weather, BookingQuery booking,
                     ObjectProvider<CurrentNotices> notices) {
        this.notices = notices;
        this.live = live;
        this.spaces = spaces;
        this.weather = weather;
        this.booking = booking;
    }

    VisitFacts read(UUID spaceId, Instant now) {
        SpaceProfile profile = spaces.profile(spaceId).orElseThrow();
        ZoneId zone = profile.timezone();
        Map<String, Object> state = live.current(spaceId).orElse(Map.of());
        Integer people = null;
        String level = null;
        if (state.get("occupancy") instanceof Map<?, ?> occupancy && occupancy.get("count") instanceof Number n) {
            people = n.intValue();
            level = occupancy.get("level") == null ? null : occupancy.get("level").toString();
        }
        String closedUntil = null;
        String closureFrom = null;
        for (Map<String, Object> c : booking.closures(spaceId, now, now.plus(AHEAD))) {
            Instant from = Instant.parse(c.get("starts_at").toString());
            if (!from.isAfter(now)) {
                closedUntil = hour(Instant.parse(c.get("ends_at").toString()), zone);
            } else if (closureFrom == null) {
                closureFrom = hour(from, zone);
            }
        }
        SpaceWeather forecast = weather.weather(spaceId);
        boolean closed = forecast.closedEnclosure();
        boolean usable = forecast.available() && !closed;
        SpaceWeather.RainAlert rain = usable ? forecast.rainAlert() : null;
        Double measured = measured(state, "temperature");
        Double temperature = measured != null ? measured
                : usable && forecast.showTemperature() ? forecast.hours().get(0).temperature() : null;
        String unit = measured == null && "fahrenheit".equals(forecast.temperatureUnit()) ? "°F" : "°C";
        Double celsius = temperature == null ? null : "°F".equals(unit) ? (temperature - 32) * 5 / 9 : temperature;
        // La humedad medida solo acompaña a la temperatura medida: no se mezcla con la del pronóstico.
        Double humidity = measured == null ? null : measured(state, "relative_humidity");
        ComfortIndex.Level heat = ComfortIndex.compute(null, celsius, humidity, null).heatLevel();
        boolean humid = humidity != null && heat.compareTo(ComfortIndex.compute(null, celsius, null, null).heatLevel()) > 0;
        Double sensorUv = measured(state, "uv_index");
        Double uv = sensorUv != null ? sensorUv : usable ? forecast.uvIndex() : null;
        Boolean open = profile.openingHours().days().isEmpty() ? null : profile.openingHours().isOpen(now, zone);
        return new VisitFacts(open, people, profile.capacity() > 0 ? profile.capacity() : null, level, closedUntil, closureFrom,
                usable, temperature, unit, heat, humid,
                rain == null ? null : hour(rain.at(), zone), rain == null ? null : rain.probabilityPercent(),
                closed ? null : uv, titles(spaceId));
    }

    private List<String> titles(UUID spaceId) {
        CurrentNotices source = notices.getIfAvailable();
        return source == null ? List.of()
                : source.publicTitles(spaceId).stream().limit(2).map(t -> FreeText.mask(FreeText.neutralize(t))).toList();
    }

    /** Valor vigente de una variable en las condiciones actuales, o nulo si no se mide o está vencido. */
    private static Double measured(Map<String, Object> state, String code) {
        if (state.get("variables") instanceof List<?> variables) {
            for (Object item : variables) {
                if (item instanceof Map<?, ?> v && code.equals(v.get("code")) && v.get("value") instanceof Number n) {
                    return n.doubleValue();
                }
            }
        }
        return null;
    }

    private static String hour(Instant at, ZoneId zone) {
        return DateTimeFormatter.ofPattern("HH:mm").format(at.atZone(zone));
    }
}
