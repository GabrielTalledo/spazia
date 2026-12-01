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
import pe.edu.pucp.tesis.spazia.telemetry.ReadingsView;

/**
 * Reúne solo datos públicos del espacio (CAMBIO-019): ocupación y horario, cierres vigentes o próximos, pronóstico si está activo e
 * índice UV del sensor o del pronóstico y títulos de avisos para todo público (neutralizados). Sin datos de personas; un dato de más de
 * 15 minutos no se usa.
 */
@Component
class VisitFactsReader {

    private static final Duration STALE = Duration.ofMinutes(15);
    private static final Duration AHEAD = Duration.ofHours(6);

    private final LiveStateSource live;
    private final ReadingsView readings;
    private final SpaceDirectory spaces;
    private final SpaceWeatherQuery weather;
    private final BookingQuery booking;
    private final ObjectProvider<CurrentNotices> notices;

    VisitFactsReader(LiveStateSource live, ReadingsView readings, SpaceDirectory spaces, SpaceWeatherQuery weather,
                     BookingQuery booking, ObjectProvider<CurrentNotices> notices) {
        this.notices = notices;
        this.live = live;
        this.readings = readings;
        this.spaces = spaces;
        this.weather = weather;
        this.booking = booking;
    }

    VisitFacts read(UUID spaceId, Instant now) {
        SpaceProfile profile = spaces.profile(spaceId).orElseThrow();
        ZoneId zone = profile.timezone();
        Map<?, ?> occupancy = live.current(spaceId).map(s -> s.get("occupancy") instanceof Map<?, ?> o ? o : null).orElse(null);
        Integer people = null;
        String level = null;
        if (occupancy != null && occupancy.get("count") instanceof Number n && occupancy.get("ts") != null
                && Instant.parse(occupancy.get("ts").toString()).isAfter(now.minus(STALE))) {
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
        Boolean open = profile.openingHours().days().isEmpty() ? null : profile.openingHours().isOpen(now, zone);
        return new VisitFacts(open, people, profile.capacity() > 0 ? profile.capacity() : null, level, closedUntil, closureFrom,
                usable,
                usable && forecast.showTemperature() ? forecast.hours().get(0).temperature() : null,
                "fahrenheit".equals(forecast.temperatureUnit()) ? "°F" : "°C",
                rain == null ? null : hour(rain.at(), zone), rain == null ? null : rain.probabilityPercent(),
                closed ? null : uv(spaceId, now, usable ? forecast.uvIndex() : null), titles(spaceId));
    }

    private List<String> titles(UUID spaceId) {
        CurrentNotices source = notices.getIfAvailable();
        return source == null ? List.of()
                : source.publicTitles(spaceId).stream().limit(2).map(t -> FreeText.mask(FreeText.neutralize(t))).toList();
    }

    /** El sensor del espacio manda sobre el pronóstico. */
    private Double uv(UUID spaceId, Instant now, Double forecast) {
        return readings.latest(spaceId, "uv_index").filter(l -> l.ts().isAfter(now.minus(STALE))).map(ReadingsView.Latest::value)
                .orElse(forecast);
    }

    private static String hour(Instant at, ZoneId zone) {
        return DateTimeFormatter.ofPattern("HH:mm").format(at.atZone(zone));
    }
}
