package pe.edu.pucp.tesis.spazia.reporting.internal.alarms;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Indicadores de desempeño de alarmas con un caso calculado a mano (CAMBIO-019). */
class AlarmStatsTest {

    private static final Instant FROM = Instant.parse("2026-11-27T05:00:00Z");
    private static final Instant TO = Instant.parse("2026-11-29T05:00:00Z");
    private static final ZoneId ZONE = ZoneId.of("America/Lima");

    private final AlarmStats.Rule noisy = rule("above");
    private final AlarmStats.Rule quiet = rule("below");

    @Test
    void calculaTasaTiemposReglasIntermitentesYAbiertas() {
        Instant first = Instant.parse("2026-11-27T12:00:00Z");
        List<AlarmStats.Alarm> alarms = List.of(
                alarm(noisy, first, first.plusSeconds(60), first.plusSeconds(120)),
                alarm(noisy, first.plusSeconds(20), first.plusSeconds(200), first.plusSeconds(320)),
                alarm(noisy, first.plusSeconds(60), null, first.plusSeconds(90)),
                alarm(quiet, Instant.parse("2026-11-28T12:00:00Z"), null, null),
                // Anterior al período y aún abierta: no cuenta en la tasa, pero sí como abierta mucho tiempo.
                alarm(quiet, FROM.minusSeconds(3600), null, null));

        AlarmStats.Result r = AlarmStats.compute(alarms, FROM, TO, ZONE);

        assertThat(r.total()).isEqualTo(4);
        assertThat(r.alarmsPerHour()).isEqualTo(0.0833);
        assertThat(r.acknowledgedCount()).isEqualTo(2);
        assertThat(r.meanSecondsToAck()).isEqualTo(120.0);
        assertThat(r.closedCount()).isEqualTo(3);
        assertThat(r.meanSecondsToClose()).isEqualTo(150.0);
        assertThat(r.daily()).extracting(AlarmStats.Day::count).containsExactly(3L, 1L);
        assertThat(r.topRules()).extracting(AlarmStats.RuleCount::rule).containsExactly(noisy, quiet);
        assertThat(r.chattering()).containsExactly(new AlarmStats.Chattering(noisy, 3, first));
        assertThat(r.standingCount()).isEqualTo(1);
        assertThat(r.standing().get(0).openedAt()).isEqualTo(FROM.minusSeconds(3600));
    }

    @Test
    void sinAlertasNoInventaTiemposNiIntermitencias() {
        AlarmStats.Result r = AlarmStats.compute(List.of(), FROM, TO, ZONE);

        assertThat(r.total()).isZero();
        assertThat(r.meanSecondsToAck()).isNull();
        assertThat(r.meanSecondsToClose()).isNull();
        assertThat(r.chattering()).isEmpty();
        assertThat(r.daily()).hasSize(2);
    }

    private static AlarmStats.Rule rule(String operator) {
        return new AlarmStats.Rule(UUID.randomUUID(), "variable", "temp_c", operator, BigDecimal.ONE, BigDecimal.TEN, "medium");
    }

    private static AlarmStats.Alarm alarm(AlarmStats.Rule rule, Instant opened, Instant acknowledged, Instant closed) {
        return new AlarmStats.Alarm(UUID.randomUUID(), rule, opened, acknowledged, closed);
    }
}
