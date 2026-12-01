package pe.edu.pucp.tesis.spazia.recommendation.internal;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.UUID;
import org.springframework.stereotype.Component;
import pe.edu.pucp.tesis.spazia.booking.ExpectedCondition;
import pe.edu.pucp.tesis.spazia.booking.ExpectedConditionSource;
import pe.edu.pucp.tesis.spazia.space.SpaceDirectory;
import pe.edu.pucp.tesis.spazia.telemetry.ComfortIndex;
import pe.edu.pucp.tesis.spazia.telemetry.ComfortIndex.Level;
import pe.edu.pucp.tesis.spazia.telemetry.ReadingsView;

/**
 * Condición esperada de una franja a partir del perfil horario histórico (FE-01, NE-04): exige al menos cuatro semanas (28 días con
 * dato); con menos responde «datos insuficientes» y nunca inventa un nivel.
 */
@Component
class HourlyExpectedCondition implements ExpectedConditionSource {

    static final int MIN_DAYS = 28;
    private static final int WINDOW_DAYS = 90;

    private final ReadingsView readings;
    private final SpaceDirectory spaces;
    private final Clock clock;

    HourlyExpectedCondition(ReadingsView readings, SpaceDirectory spaces, Clock clock) {
        this.readings = readings;
        this.spaces = spaces;
        this.clock = clock;
    }

    @Override
    public ExpectedCondition expected(UUID spaceId, Instant startsAt, Instant endsAt) {
        ZoneId zone = spaces.timezone(spaceId);
        Instant since = clock.instant().minus(Duration.ofDays(WINDOW_DAYS));
        var uv = readings.hourlyProfile(spaceId, "uv_index", zone, since);
        var temp = readings.hourlyProfile(spaceId, "temperature", zone, since);
        var hum = readings.hourlyProfile(spaceId, "relative_humidity", zone, since);
        int days = Math.max(uv.daysOfData(), temp.daysOfData());
        if (days < MIN_DAYS) {
            return ExpectedCondition.insufficient();
        }
        Level worst = null;
        for (Instant t = startsAt; t.isBefore(endsAt); t = t.plus(Duration.ofHours(1))) {
            int hour = t.atZone(zone).getHour();
            var r = ComfortIndex.compute(uv.meanByHour().get(hour), temp.meanByHour().get(hour), hum.meanByHour().get(hour), null);
            if (r.level() != null && (worst == null || r.level().ordinal() > worst.ordinal())) {
                worst = r.level();
            }
        }
        return worst == null ? ExpectedCondition.insufficient() : new ExpectedCondition(worst.code(), "hourly_profile", days / 7);
    }
}
