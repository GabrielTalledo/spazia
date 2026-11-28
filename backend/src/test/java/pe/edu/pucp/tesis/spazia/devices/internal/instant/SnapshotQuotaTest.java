package pe.edu.pucp.tesis.spazia.devices.internal.instant;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** SPEC-024 R6 (FE-103): espera hasta liberar cupo y aviso al cruzar la mitad de cada ventana. */
class SnapshotQuotaTest {

    private static final Instant NOW = Instant.parse("2026-11-28T15:00:00Z");

    private static SnapshotQuota.Usage usage(int hour, int day, Instant oldest) {
        return new SnapshotQuota.Usage(hour, 6, day, 20, NOW, Optional.ofNullable(oldest), NOW.plus(Duration.ofHours(10)));
    }

    @Test
    @DisplayName("R6: con 6 vistas en la hora, espera hasta que la más antigua cumpla una hora")
    void retryAfterHour() {
        var wait = SnapshotQuota.retryAfter(usage(6, 6, NOW.minus(Duration.ofMinutes(20))), NOW);
        assertThat(wait).contains(Duration.ofMinutes(40));
        assertThat(SnapshotQuota.retryAfter(usage(5, 5, NOW.minus(Duration.ofMinutes(20))), NOW)).isEmpty();
    }

    @Test
    @DisplayName("R6: con 20 en el día espera hasta el día siguiente; el aviso sale solo al pasar la mitad")
    void dayAndHalf() {
        assertThat(SnapshotQuota.retryAfter(usage(2, 20, NOW.minus(Duration.ofMinutes(5))), NOW)).contains(Duration.ofHours(10));
        assertThat(SnapshotQuota.halfCrossed(usage(3, 4, null))).containsExactly("hour");
        assertThat(SnapshotQuota.halfCrossed(usage(4, 10, null))).containsExactly("day");
        assertThat(SnapshotQuota.halfCrossed(usage(2, 4, null))).isEmpty();
    }
}
