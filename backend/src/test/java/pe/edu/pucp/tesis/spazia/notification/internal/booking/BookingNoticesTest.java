package pe.edu.pucp.tesis.spazia.notification.internal.booking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;
import pe.edu.pucp.tesis.spazia.booking.EventRegistrationChanged;
import pe.edu.pucp.tesis.spazia.booking.ReservationReleased;
import pe.edu.pucp.tesis.spazia.booking.ReservationSeriesOccurrenceConflicted;
import pe.edu.pucp.tesis.spazia.booking.WaitlistOfferIssued;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Avisos de los eventos de F5 de booking (SPEC-025 R6, R9, R16; DPR-091): bandeja y correo para la persona afectada, textos sin
 * identificadores ni culpa, y un solo aviso por persona y canal aunque el mismo hecho llegue dos veces.
 */
@SpringBootTest(properties = "spazia.scheduling.poll-enabled=false")
class BookingNoticesTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Pattern UUID_TEXT = Pattern.compile("[0-9a-f]{8}-[0-9a-f]{4}-");
    private static final Instant START = LocalDateTime.of(2031, 3, 8, 10, 0).atZone(ZoneId.of("America/Lima")).toInstant();
    private static final Instant END = START.plus(1, ChronoUnit.HOURS);

    @Autowired
    JdbcClient jdbc;
    @Autowired
    ApplicationEventPublisher publisher;
    @Autowired
    TransactionTemplate tx;

    @Test
    @DisplayName("Oferta de la lista de espera: aviso en la bandeja y correo con el vencimiento, sin identificadores")
    void waitlistOfferReachesInboxAndEmail() {
        UUID space = space();
        UUID user = person(true);
        Instant expires = Instant.now().plus(3, ChronoUnit.DAYS);
        publish(new WaitlistOfferIssued(UUID.randomUUID(), UUID.randomUUID(), space, user, null, START, END, expires, Instant.now()));

        JsonNode payload = awaitPayload("waitlist_offer", user);
        assertThat(payload.path("title").asString()).isEqualTo("Se liberó la franja que esperabas");
        assertThat(payload.path("body").asString()).contains("Acéptala antes del").contains("10:00");
        assertThat(payload.path("path").asString()).isEqualTo("/bookings");
        assertThat(channels("waitlist_offer", user)).containsExactlyInAnyOrder("platform", "email");
        assertThat(jdbc.sql("SELECT email_kind FROM notification WHERE source_kind = 'waitlist_offer' AND recipient_id = ? "
                + "AND channel = 'email'").param(user).query(String.class).single()).isEqualTo("reservation");
        assertThat(UUID_TEXT.matcher(payload.toString()).find()).isFalse();
    }

    @Test
    @DisplayName("Liberación por ausencia: aviso sin culpa; sin consentimiento de correo solo llega a la bandeja")
    void releasedNoticeHasNoBlame() {
        UUID space = space();
        UUID user = person(false);
        publish(new ReservationReleased(UUID.randomUUID(), UUID.randomUUID(), space, user, START, END,
                ReservationReleased.Reason.NO_SHOW, Instant.now()));

        JsonNode payload = awaitPayload("reservation_released", user);
        assertThat(payload.path("title").asString()).isEqualTo("Tu reserva se liberó");
        assertThat(payload.toString().toLowerCase()).doesNotContain("penalidad", "incumplimiento", "sanción", "multa", "castigo");
        assertThat(channels("reservation_released", user)).containsExactly("platform");
        assertThat(UUID_TEXT.matcher(payload.toString()).find()).isFalse();
    }

    @Test
    @DisplayName("Ocurrencia de una serie en conflicto: aviso con la fecha que no se reservó")
    void seriesConflictNotice() {
        UUID space = space();
        UUID user = person(true);
        publish(new ReservationSeriesOccurrenceConflicted(UUID.randomUUID(), UUID.randomUUID(), space, user, START, END, Instant.now()));

        JsonNode payload = awaitPayload("series_conflict", user);
        assertThat(payload.path("title").asString()).isEqualTo("Una fecha de tu reserva semanal no se pudo reservar");
        assertThat(payload.path("body").asString()).contains("10:00");
        assertThat(channels("series_conflict", user)).containsExactlyInAnyOrder("platform", "email");
    }

    @Test
    @DisplayName("Inscripción en un evento: constancia con el título y el inicio en la hora del espacio, en la bandeja y por correo")
    void eventRegistrationNotice() {
        UUID space = space();
        UUID user = person(true);
        publish(new EventRegistrationChanged(UUID.randomUUID(), UUID.randomUUID(), space, UUID.randomUUID(), user,
                EventRegistrationChanged.Change.REGISTERED, "Taller de vóley", START, Instant.now()));

        JsonNode payload = awaitPayload("event_registration", user);
        assertThat(payload.path("title").asString()).isEqualTo("Inscripción confirmada");
        assertThat(payload.path("body").asString()).contains("«Taller de vóley»").contains("8 de marzo, 10:00");
        assertThat(payload.path("path").asString()).isEqualTo("/events");
        assertThat(channels("event_registration", user)).containsExactlyInAnyOrder("platform", "email");
    }

    @Test
    @DisplayName("Reenvío del mismo hecho (mismo evento o reemitido): un solo aviso por persona y canal")
    void redeliveryIsIdempotent() {
        UUID space = space();
        UUID user = person(true);
        UUID series = UUID.randomUUID();
        ReservationSeriesOccurrenceConflicted first =
                new ReservationSeriesOccurrenceConflicted(UUID.randomUUID(), series, space, user, START, END, Instant.now());
        publish(first);
        publish(first);
        publish(new ReservationSeriesOccurrenceConflicted(UUID.randomUUID(), series, space, user, START, END, Instant.now()));

        await().atMost(Duration.ofSeconds(20)).until(() -> completed(series) == 3);
        assertThat(channels("series_conflict", user)).containsExactlyInAnyOrder("platform", "email");
    }

    private void publish(Object event) {
        tx.executeWithoutResult(s -> publisher.publishEvent(event));
    }

    private JsonNode awaitPayload(String kind, UUID user) {
        await().atMost(Duration.ofSeconds(20)).until(() -> !channels(kind, user).isEmpty());
        String text = jdbc.sql("SELECT payload::text FROM notification WHERE source_kind = ? AND recipient_id = ? AND channel = 'platform'")
                .param(kind).param(user).query(String.class).single();
        return JSON.readTree(text);
    }

    private List<String> channels(String kind, UUID user) {
        return jdbc.sql("SELECT channel FROM notification WHERE source_kind = ? AND recipient_id = ?").param(kind).param(user)
                .query(String.class).list();
    }

    private long completed(UUID series) {
        return jdbc.sql("SELECT count(*) FROM event_publication WHERE listener_id LIKE '%BookingNotices%' "
                        + "AND serialized_event LIKE ? AND completion_date IS NOT NULL")
                .param("%" + series + "%").query(Long.class).single();
    }

    private UUID space() {
        UUID id = UUID.randomUUID();
        String day = "[[\"06:00\",\"22:00\"]]";
        jdbc.sql("""
                INSERT INTO space (space_id, name, slug, kind, capacity, opening_hours, color, public_data_enabled, status)
                VALUES (:s, 'Cancha', :slug, 'court', 40, CAST(:hours AS jsonb), '#112233', false, 'active')
                """).param("s", id).param("slug", id.toString().replace("-", "").substring(0, 10))
                .param("hours", "{\"mon\":%1$s,\"tue\":%1$s,\"wed\":%1$s,\"thu\":%1$s,\"fri\":%1$s,\"sat\":%1$s,\"sun\":%1$s}".formatted(day))
                .update();
        return id;
    }

    private UUID person(boolean emailConsent) {
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO app_user (app_user_id, issuer, subject, email, display_name, avatar_color, role, status)
                VALUES (:id, 'test', :id::text, :mail, 'Persona', '#445566', 'user', 'active')
                """).param("id", id).param("mail", id + "@example.test").update();
        if (emailConsent) {
            jdbc.sql("""
                    INSERT INTO notification_consent (notification_consent_id, app_user_id, channel, granted, decided_at, notice_version)
                    VALUES (?, ?, 'email', true, now(), 'v1')
                    """).param(UUID.randomUUID()).param(id).update();
        }
        return id;
    }
}
