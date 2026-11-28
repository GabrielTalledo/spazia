package pe.edu.pucp.tesis.spazia.notification.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import pe.edu.pucp.tesis.spazia.identity.FavoriteSpaces;

/**
 * SPEC-021 R4 (FE-29) con los puertos reales: {@code space_users} incluye a quien tiene el espacio como favorito (identity) y a quien
 * reservó en los últimos 180 días (booking); una cuenta no activa no entra aunque lo tenga como favorito.
 */
@SpringBootTest
class FavoriteAudienceTest {

    @Autowired
    JdbcClient jdbc;

    @Autowired
    NoticeAudiences audiences;

    @Autowired
    FavoriteSpaces favorites;

    private void favorite(UUID person, UUID space, int position) {
        jdbc.sql("INSERT INTO favorite_space (app_user_id, space_id, position) VALUES (?, ?, ?)").param(person).param(space)
                .param(position).update();
    }

    private void pastReservation(UUID space, UUID person, Instant start) {
        UUID slot = UUID.randomUUID();
        jdbc.sql("INSERT INTO calendar_slot (calendar_slot_id, space_id, slot, kind, status) "
                        + "VALUES (?, ?, tstzrange(?, ?), 'reservation', 'active')")
                .param(slot).param(space).param(NotificationStore.utc(start)).param(NotificationStore.utc(start.plusSeconds(3600)))
                .update();
        jdbc.sql("INSERT INTO reservation (reservation_id, space_id, calendar_slot_id, app_user_id, status, starts_at, ends_at, "
                        + "party_size) VALUES (?, ?, ?, ?, 'completed', ?, ?, 2)")
                .param(UUID.randomUUID()).param(space).param(slot).param(person).param(NotificationStore.utc(start))
                .param(NotificationStore.utc(start.plusSeconds(3600))).update();
    }

    @Test
    @DisplayName("R4/FE-29: space_users = favorito activo + reserva reciente; favorito deshabilitado y reserva antigua quedan fuera")
    void spaceUsersIncludeFavorites() {
        NotificationFixture fx = new NotificationFixture(jdbc);
        UUID space = fx.space();
        UUID other = fx.space();
        UUID fan = fx.person("user");
        UUID disabled = fx.person("user");
        UUID recent = fx.person("user");
        UUID old = fx.person("user");
        jdbc.sql("UPDATE app_user SET status = 'disabled' WHERE app_user_id = ?").param(disabled).update();
        favorite(fan, other, 1);
        favorite(fan, space, 2);
        favorite(disabled, space, 1);
        Instant now = Instant.now();
        pastReservation(space, recent, now.minus(Duration.ofDays(10)));
        pastReservation(space, old, now.minus(Duration.ofDays(200)));

        assertThat(favorites.favoritesOf(fan)).containsExactly(other, space);
        assertThat(favorites.usersFavoriting(space)).containsExactly(fan);

        Map<UUID, String> people = audiences.resolve(space, new NoticeAudiences.Audience("space_users", null, null), now);
        assertThat(people).containsEntry(fan, "favorite").containsEntry(recent, "recent_reservation")
                .doesNotContainKeys(disabled, old);
    }
}
