package pe.edu.pucp.tesis.spazia.booking.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.time.ZoneId;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import pe.edu.pucp.tesis.spazia.space.OpeningHours;
import pe.edu.pucp.tesis.spazia.space.SpaceProfile;

/** FE-08: reglas puras de la solicitud (horario, duración) y coherencia de la política por defecto. */
class ReservationRulesTest {

    private static final ZoneId LIMA = ZoneId.of("America/Lima");

    @Test
    @DisplayName("FE-08: con horario vacío (siempre cerrado) la reserva se rechaza con outside_hours")
    void emptyOpeningHoursRejectsWithOutsideHours() {
        SpaceProfile closed = new SpaceProfile(10, 0.4, 0.8, 0.05, LIMA, new OpeningHours(Map.of()));
        Instant from = Instant.parse("2030-01-02T15:00:00Z");
        assertThatThrownBy(() -> ReservationRules.check(Policy.DEFAULT, closed, from, from.plusSeconds(3600), 2, Instant.parse("2030-01-01T00:00:00Z")))
                .isInstanceOfSatisfying(BookingException.class, e -> assertThat(e.code()).isEqualTo("outside_hours"));
        assertThat(Policy.DEFAULT.issues()).isEmpty();
    }

    @Test
    @DisplayName("FE-08: una política con duraciones que no son múltiplos de la franja se rechaza")
    void policyDurationsMustBeMultiplesOfTheSlot() {
        Policy bad = new Policy(45, 60, 120, 14, 3, 60, 15, false, 1);
        assertThat(bad.issues()).extracting(i -> i.field()).contains("slot_minutes");
    }
}
