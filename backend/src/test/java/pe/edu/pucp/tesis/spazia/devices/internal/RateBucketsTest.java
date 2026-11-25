package pe.edu.pucp.tesis.spazia.devices.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** SPEC-006 R46: el cubo no castiga la entrega desordenada de SQS estándar, pero sí la ráfaga real. */
class RateBucketsTest {

    private static final RateBuckets.Limit LIMIT = new RateBuckets.Limit("node_msg", 5, 5);
    private static final Duration TOLERANCE = Duration.ofSeconds(120);

    private static int admitted(List<Instant> arrivals, Duration tolerance) {
        double tokens = LIMIT.capacity();
        Instant last = arrivals.get(0);
        int granted = 0;
        for (Instant at : arrivals) {
            RateBuckets.Step step = RateBuckets.step(tokens, last, LIMIT, at, tolerance);
            tokens = step.tokens();
            last = step.refilledAt();
            granted += step.granted() ? 1 : 0;
        }
        return granted;
    }

    @Test
    @DisplayName("R46: 600 mensajes a 4 msg/s entregados en desorden entran todos; sin tolerancia se pierden algunos")
    void reorderedBacklogAtFourPerSecondIsAdmitted() {
        Instant start = Instant.parse("2026-01-01T00:00:00Z");
        List<Instant> arrivals = new ArrayList<>();
        for (int i = 0; i < 600; i++) {
            arrivals.add(start.plusMillis(250L * i));
        }
        // Desorden por bloques de 40 (10 s), como una cola estándar tras un atraso.
        Random random = new Random(7);
        for (int from = 0; from < 600; from += 40) {
            Collections.shuffle(arrivals.subList(from, from + 40), random);
        }
        assertThat(admitted(arrivals, TOLERANCE)).isEqualTo(600);
        assertThat(admitted(arrivals, Duration.ZERO)).isLessThan(600);
    }

    @Test
    @DisplayName("R46: una ráfaga con el mismo received_at sigue limitada a 5 fichas")
    void sameInstantBurstIsStillLimited() {
        Instant at = Instant.parse("2026-01-01T00:00:00Z");
        List<Instant> burst = Collections.nCopies(50, at);
        assertThat(admitted(burst, TOLERANCE)).isEqualTo(5);
    }
}
