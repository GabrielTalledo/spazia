package pe.edu.pucp.tesis.spazia.booking.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import pe.edu.pucp.tesis.spazia.booking.ReservationLookup;

/** SPEC-021 §2.2: el puerto de reservas da la audiencia por rango (solo confirmadas que se cruzan) y relee la reserva del recordatorio. */
@SpringBootTest
class BookingReservationLookupTest {

    @Autowired
    JdbcClient jdbc;

    @Autowired
    ReservationLookup lookup;

    private UUID space() {
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO space (space_id, name, slug, kind, capacity, opening_hours, color, public_data_enabled, status)
                VALUES (?, 'Cancha', ?, 'court', 40, '{}'::jsonb, '#112233', false, 'active')
                """).param(id).param(id.toString().replace("-", "").substring(0, 10)).update();
        return id;
    }

    private UUID person() {
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO app_user (app_user_id, issuer, subject, email, display_name, avatar_color, role, status)
                VALUES (?, 'test', ?, ?, 'Persona', '#445566', 'user', 'active')
                """).param(id).param(id.toString()).param(id + "@example.test").update();
        return id;
    }

    private UUID reservation(UUID space, UUID person, Instant start, String status) {
        UUID slot = UUID.randomUUID();
        OffsetDateTime from = OffsetDateTime.ofInstant(start, ZoneOffset.UTC);
        OffsetDateTime to = from.plusHours(1);
        String slotStatus = "confirmed".equals(status) ? "active" : "cancelled";
        jdbc.sql("INSERT INTO calendar_slot (calendar_slot_id, space_id, slot, kind, status) "
                        + "VALUES (?, ?, tstzrange(?, ?), 'reservation', ?)")
                .param(slot).param(space).param(from).param(to).param(slotStatus).update();
        UUID id = UUID.randomUUID();
        jdbc.sql("INSERT INTO reservation (reservation_id, space_id, calendar_slot_id, app_user_id, status, starts_at, ends_at, "
                        + "party_size) VALUES (?, ?, ?, ?, ?, ?, ?, 3)")
                .param(id).param(space).param(slot).param(person).param(status).param(from).param(to).update();
        return id;
    }

    @Test
    @DisplayName("Rango: solo confirmadas que se cruzan con [from, to); confirmed() vacío si se canceló u otro espacio; titulares por id")
    void lookupByRangeAndId() {
        UUID space = space();
        UUID inside = person();
        UUID cancelled = person();
        UUID outside = person();
        Instant base = Instant.now().plus(Duration.ofDays(2)).truncatedTo(ChronoUnit.HOURS);
        UUID kept = reservation(space, inside, base, "confirmed");
        UUID dropped = reservation(space, cancelled, base.plus(Duration.ofHours(1)), "cancelled");
        reservation(space, outside, base.plus(Duration.ofHours(5)), "confirmed");

        assertThat(lookup.holdersOverlapping(space, base.plus(Duration.ofMinutes(30)), base.plus(Duration.ofHours(3))))
                .containsExactly(inside);
        assertThat(lookup.confirmed(space, kept)).hasValueSatisfying(s -> {
            assertThat(s.userId()).isEqualTo(inside);
            assertThat(s.startsAt()).isEqualTo(base);
            assertThat(s.partySize()).isEqualTo(3);
        });
        assertThat(lookup.confirmed(space, dropped)).isEmpty();
        assertThat(lookup.confirmed(space(), kept)).isEmpty();
        assertThat(lookup.holdersOf(space, List.of(kept, dropped))).containsExactlyInAnyOrder(inside, cancelled);
    }
}
