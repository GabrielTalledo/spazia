package pe.edu.pucp.tesis.spazia.alerting.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import pe.edu.pucp.tesis.spazia.alerting.internal.AlertStore.AlertRow;
import pe.edu.pucp.tesis.spazia.space.SpaceDirectory;
import pe.edu.pucp.tesis.spazia.telemetry.ReadingsView;
import pe.edu.pucp.tesis.spazia.telemetry.ReadingsView.Minute;

/** CAMBIO-019: el simulador abre y cierra en los mismos instantes que el motor ante las mismas muestras (umbral, espera, histéresis). */
class RuleSimulatorTest {

    private static final Instant FROM = Instant.parse("2026-11-20T12:00:00Z");
    private static final Duration MINUTE = Duration.ofMinutes(1);
    private final UUID space = UUID.randomUUID();
    private final AlertRule rule = new AlertRule(UUID.randomUUID(), space, "variable", "temp_c", "above", null, 30.0, 180, 2.0,
            "medium", 30, true, null, "none");

    /** Un pico que no cumple la espera, un episodio con rebote en la banda, un hueco sin datos y otro que sigue abierto al final. */
    private static List<Minute> samples() {
        double[] values = {25, 31, 31, 25, 25, 25, 25, 25, 31, 32, 33, 35, 32, 29, 29, 27, 27.5, 31, 27, 27, -1, -1, -1, -1, 27, 27, 27,
                25, 25, 31, 31, 31, 31, 31, 34, 31};
        List<Minute> minutes = new ArrayList<>();
        for (int i = 0; i < values.length; i++) {
            if (values[i] >= 0) {
                minutes.add(new Minute(FROM.plus(MINUTE.multipliedBy(i)), values[i], values[i], values[i]));
            }
        }
        return minutes;
    }

    @Test
    @DisplayName("Mismas muestras, mismas aperturas y cierres que el motor")
    void matchesEngine() {
        List<Minute> minutes = samples();
        Instant to = FROM.plus(MINUTE.multipliedBy(36));

        RuleSimulator.Result simulated = RuleSimulator.run(rule, minutes, FROM, to);
        List<String> engine = replayWithEngine(rule, minutes, to);

        assertThat(simulated.episodes().stream().map(e -> e.openedAt() + " " + e.closedAt()).toList()).isEqualTo(engine);
        assertThat(simulated.firedCount()).isEqualTo(2);
        assertThat(simulated.sampleCount()).isEqualTo(minutes.size());
        assertThat(simulated.episodes().getFirst().peakValue()).isEqualTo(35.0);
        assertThat(simulated.episodes().getLast().closedAt()).isNull();
        assertThat(simulated.totalSeconds())
                .isEqualTo(simulated.episodes().stream().mapToLong(RuleSimulator.Episode::durationSeconds).sum());
    }

    @Test
    @DisplayName("Una permanencia de 10 minutos abre al cumplirse, en el motor y en el simulador")
    void longHoldOpens() {
        AlertRule tenMinutes = new AlertRule(UUID.randomUUID(), space, "variable", "temp_c", "above", null, 30.0, 600, 1.0, "medium",
                30, true, null, "none");
        List<Minute> minutes = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            minutes.add(new Minute(FROM.plus(MINUTE.multipliedBy(i)), 35, 35, 35));
        }
        Instant to = FROM.plus(MINUTE.multipliedBy(20));
        String expected = FROM.plusSeconds(600) + " null";

        assertThat(replayWithEngine(tenMinutes, minutes, to)).containsExactly(expected);
        assertThat(RuleSimulator.run(tenMinutes, minutes, FROM, to).episodes())
                .extracting(e -> e.openedAt() + " " + e.closedAt()).containsExactly(expected);
    }

    /** El motor real con un almacén en memoria y el reloj avanzando minuto a minuto. */
    private List<String> replayWithEngine(AlertRule rule, List<Minute> minutes, Instant to) {
        Instant[] now = {FROM};
        AlertRow[] active = {null};
        List<String> episodes = new ArrayList<>();
        ReadingsView readings = mock(ReadingsView.class);
        when(readings.minutes(any(), any(), any(), any())).thenAnswer(i -> minutes.stream()
                .filter(m -> !m.ts().isBefore(i.getArgument(2)) && !m.ts().plus(MINUTE).isAfter(now[0])).toList());
        RuleStore rules = mock(RuleStore.class);
        when(rules.enabledForSpace(space)).thenReturn(List.of(rule));
        AlertStore alerts = mock(AlertStore.class);
        when(alerts.activeLocked(any(), any())).thenAnswer(i -> Optional.ofNullable(active[0]));
        when(alerts.insertIfNoneOpen(any(), any(), any(), any())).thenAnswer(i -> {
            active[0] = row(rule, i.getArgument(0), "open", i.getArgument(2), null);
            return true;
        });
        doAnswer(i -> {
            String state = i.getArgument(1);
            if ("closed".equals(state)) {
                episodes.add(active[0].openedAt() + " " + i.getArgument(3));
                active[0] = null;
            } else {
                active[0] = row(rule, active[0].alertId(), state, active[0].openedAt(), i.getArgument(2));
            }
            return null;
        }).when(alerts).update(any(), any(), any(), any(), any());
        SpaceDirectory spaces = mock(SpaceDirectory.class);
        when(spaces.timezone(space)).thenReturn(ZoneId.of("America/Lima"));
        AlertEngine engine = new AlertEngine(rules, alerts, new RuleSignals(readings, null, spaces), mock(AlertTransitions.class),
                spaces, mock(PlatformTransactionManager.class), Clock.systemUTC());
        for (now[0] = FROM.plus(MINUTE); !now[0].isAfter(to); now[0] = now[0].plus(MINUTE)) {
            engine.evaluateSpace(space, now[0], null);
        }
        if (active[0] != null) {
            episodes.add(active[0].openedAt() + " null");
        }
        return episodes;
    }

    private AlertRow row(AlertRule rule, UUID id, String state, Instant openedAt, Instant closingSince) {
        return new AlertRow(id, space, rule.alertRuleId(), state, rule.severity(), openedAt, null, null, closingSince, null, null, null,
                rule.variableCode(), rule.escalationMinutes(), null, null);
    }
}
