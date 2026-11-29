package pe.edu.pucp.tesis.spazia.booking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * FE-07 (RF-10, SPEC-025 R5, INV-04) y FE-04 (R23, CP-34): cada ocurrencia de la serie pasa por la política y la exclusión; la que
 * choca se informa sin detener a las demás, y cada ocurrencia creada lleva un único recordatorio, como una reserva normal. Al
 * cancelarla (R7), la política decide qué fechas se liberan y cuáles se conservan.
 */
@SpringBootTest(properties = "spazia.scheduling.poll-enabled=false")
@AutoConfigureMockMvc
class ReservationSeriesApiTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcClient jdbc;

    private JsonNode createSeries(UUID space, UUID user, LocalDate first, LocalDate until) throws Exception {
        String body = """
                {"by_weekday":[1,2,3,4,5,6,7],"interval_weeks":1,"start_time":"10:00","duration_minutes":60,
                 "first_date":"%s","until_date":"%s"}""".formatted(first, until);
        MockHttpServletResponse r = mvc.perform(post("/api/v1/spaces/{s}/reservation-series", space).with(BookingFixture.as(user, "user"))
                .header("Origin", BookingFixture.ORIGIN).header("X-CSRF-Token", "t").contentType(MediaType.APPLICATION_JSON)
                .content(body)).andReturn().getResponse();
        assertThat(r.getStatus()).as(r.getContentAsString()).isEqualTo(201);
        return JSON.readTree(r.getContentAsString());
    }

    @Test
    @DisplayName("R5 / INV-04: serie de 6 con la 3.ª sobre un cierre: 5 creadas, 1 conflicto slot_taken y ninguna franja superpuesta")
    void seriesWithOneConflictCreatesTheRest() throws Exception {
        BookingFixture fx = new BookingFixture(jdbc);
        UUID space = fx.space(30);
        fx.policy(space, false, false, 10, 1);
        UUID ana = fx.person("user");
        LocalDate first = LocalDate.now(BookingFixture.LIMA).plusDays(2);
        Instant third = first.plusDays(2).atTime(10, 0).atZone(BookingFixture.LIMA).toInstant();
        fx.closure(space, third.minusSeconds(1800), third.plusSeconds(1800));

        JsonNode result = createSeries(space, ana, first, first.plusDays(5));

        assertThat(result.path("created").size()).isEqualTo(5);
        assertThat(result.path("conflicts").size()).isEqualTo(1);
        assertThat(result.path("conflicts").get(0).path("conflict_code").asString()).isEqualTo("slot_taken");
        assertThat(result.path("conflicts").get(0).path("occurs_on").asString()).isEqualTo(first.plusDays(2).toString());
        assertThat(result.path("pending").size()).isZero();
        assertThat(jdbc.sql("SELECT count(*) FROM reservation WHERE space_id = ? AND series_id IS NOT NULL AND status = 'confirmed'")
                .param(space).query(Integer.class).single()).isEqualTo(5);
        assertThat(jdbc.sql("""
                SELECT count(*) FROM calendar_slot a JOIN calendar_slot b
                  ON a.space_id = b.space_id AND a.calendar_slot_id < b.calendar_slot_id AND a.slot && b.slot
                 WHERE a.space_id = ? AND a.status = 'active' AND b.status = 'active'
                """).param(space).query(Integer.class).single()).isZero();
    }

    @Test
    @DisplayName("R23 / CP-34: una serie de 3 ocurrencias programa exactamente un recordatorio por ocurrencia, sin duplicados")
    void oneReminderPerOccurrence() throws Exception {
        BookingFixture fx = new BookingFixture(jdbc);
        UUID space = fx.space(30);
        fx.policy(space, false, false, 10, 1);
        UUID ana = fx.person("user");
        LocalDate first = LocalDate.now(BookingFixture.LIMA).plusDays(3);

        JsonNode result = createSeries(space, ana, first, first.plusDays(2));

        assertThat(result.path("created").size()).isEqualTo(3);
        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> assertThat(jdbc.sql("""
                SELECT count(*) FROM reservation_reminder m JOIN reservation r ON r.reservation_id = m.reservation_id
                 WHERE r.space_id = ? AND r.series_id IS NOT NULL
                """).param(space).query(Integer.class).single()).isEqualTo(3));
        assertThat(jdbc.sql("""
                SELECT count(*) FROM (SELECT reservation_id FROM reservation_reminder WHERE space_id = ?
                                       GROUP BY reservation_id HAVING count(*) > 1) d
                """).param(space).query(Integer.class).single()).isZero();
    }

    @Test
    @DisplayName("R7: cancelar la serie libera las fechas futuras dentro del plazo y conserva, con su motivo, la que ya lo pasó")
    void cancellingTheSeriesKeepsWhatThePolicyNoLongerAllows() throws Exception {
        BookingFixture fx = new BookingFixture(jdbc);
        UUID space = fx.space(30);
        fx.policy(space, false, false, 10, 1);
        UUID ana = fx.person("user");
        LocalDate first = LocalDate.now(BookingFixture.LIMA).plusDays(2);
        JsonNode series = createSeries(space, ana, first, first.plusDays(2));
        assertThat(series.path("created").size()).isEqualTo(3);
        // Plazo de cancelación que alcanza a la primera ocurrencia (12 h después de su inicio) pero no a la segunda (24 h después).
        Instant firstStart = first.atTime(10, 0).atZone(BookingFixture.LIMA).toInstant();
        long deadline = Duration.between(Instant.now(), firstStart).toMinutes() + 12 * 60;
        jdbc.sql("UPDATE booking_policy SET cancel_deadline_minutes = ? WHERE space_id = ?").param(deadline).param(space).update();
        String path = "/api/v1/spaces/{s}/reservation-series/{id}/cancel";
        String seriesId = series.path("series").path("series_id").asString();

        MockHttpServletResponse r = mvc.perform(post(path, space, seriesId).with(BookingFixture.as(ana, "user"))
                .header("Origin", BookingFixture.ORIGIN).header("X-CSRF-Token", "t")).andReturn().getResponse();

        assertThat(r.getStatus()).as(r.getContentAsString()).isEqualTo(200);
        JsonNode out = JSON.readTree(r.getContentAsString());
        assertThat(out.path("cancelled").size()).isEqualTo(2);
        assertThat(out.path("kept").size()).isEqualTo(1);
        assertThat(out.path("kept").get(0).path("reason").asString()).isEqualTo("cancel_deadline_passed");
        assertThat(out.path("kept").get(0).path("occurrence").path("occurs_on").asString()).isEqualTo(first.toString());
        assertThat(jdbc.sql("SELECT status FROM reservation WHERE space_id = ? AND series_id IS NOT NULL ORDER BY starts_at")
                .param(space).query(String.class).list()).containsExactly("confirmed", "cancelled", "cancelled");
        assertThat(jdbc.sql("SELECT count(*) FROM calendar_slot WHERE space_id = ? AND status = 'active'").param(space)
                .query(Integer.class).single()).isEqualTo(1);
        MockHttpServletResponse again = mvc.perform(post(path, space, seriesId).with(BookingFixture.as(ana, "user"))
                .header("Origin", BookingFixture.ORIGIN).header("X-CSRF-Token", "t")).andReturn().getResponse();
        assertThat(again.getStatus()).isEqualTo(409);
        assertThat(JSON.readTree(again.getContentAsString()).path("code").asString()).isEqualTo("series_not_active");
    }
}
