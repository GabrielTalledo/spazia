package pe.edu.pucp.tesis.spazia.alerting.internal;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.time.Instant;
import org.junit.jupiter.api.Test;
import pe.edu.pucp.tesis.spazia.alerting.internal.AlertLifecycle.Signal;
import pe.edu.pucp.tesis.spazia.alerting.internal.AlertLifecycle.Snapshot;
import pe.edu.pucp.tesis.spazia.alerting.internal.AlertLifecycle.Step;

/** CP-05 e INV-11: permanencia de salida con el reloj, reapertura sin duplicar y escalada solo fuera de silencio (X-11). */
class AlertLifecycleTest {

    private static final Instant T0 = Instant.parse("2026-11-26T15:00:00Z");

    private static Snapshot open(Instant openedAt) {
        return new Snapshot("open", null, null, null, openedAt, 30);
    }

    @Test
    void closesOnlyAfterExitHoldAndReopensIfConditionReturns() {
        assertEquals(Step.OPEN, AlertLifecycle.next(null, Signal.ENTER, T0, 60, false));
        assertEquals(Step.NONE, AlertLifecycle.next(null, Signal.IN, T0, 60, false));
        assertEquals(Step.CLOSING, AlertLifecycle.next(open(T0), Signal.CLEARED, T0.plusSeconds(10), 60, false));
        Snapshot closing = new Snapshot("closing", T0.plusSeconds(10), null, null, T0, 30);
        assertEquals(Step.NONE, AlertLifecycle.next(closing, Signal.BETWEEN, T0.plusSeconds(50), 60, false));
        assertEquals(Step.CLOSE, AlertLifecycle.next(closing, Signal.UNKNOWN, T0.plusSeconds(71), 60, false));
        assertEquals(Step.REOPEN, AlertLifecycle.next(closing, Signal.ENTER, T0.plusSeconds(30), 60, false));
    }

    @Test
    void escalatesOnceAndNeverDuringQuietHours() {
        Snapshot a = open(T0);
        assertEquals(Step.NONE, AlertLifecycle.next(a, Signal.IN, T0.plusSeconds(29 * 60), 60, false));
        assertEquals(Step.ESCALATE, AlertLifecycle.next(a, Signal.IN, T0.plusSeconds(31 * 60), 60, false));
        assertEquals(Step.NONE, AlertLifecycle.next(a, Signal.IN, T0.plusSeconds(31 * 60), 60, true));
        Snapshot done = new Snapshot("open", null, null, T0.plusSeconds(1800), T0, 30);
        assertEquals(Step.NONE, AlertLifecycle.next(done, Signal.IN, T0.plusSeconds(3600), 60, false));
    }
}
