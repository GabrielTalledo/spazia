package pe.edu.pucp.tesis.spazia.booking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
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
 * FE-05 sobre eventos (SPEC-025 R13): la plaza que deja una baja se retiene para el primero de la lista y su aceptación la convierte en
 * inscripción sin exceder el cupo. DLT-028 (DPR-088): más de 10 inscripciones por minuto y persona responden 429 con Retry-After.
 */
@SpringBootTest(properties = "spazia.scheduling.poll-enabled=false")
@AutoConfigureMockMvc
class EventWaitlistApiTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcClient jdbc;

    private MockHttpServletResponse send(String path, UUID user, String body, Object... vars) throws Exception {
        var request = post(path, vars).with(BookingFixture.as(user, "user")).header("Origin", BookingFixture.ORIGIN)
                .header("X-CSRF-Token", "t");
        if (body != null) {
            request = request.contentType(MediaType.APPLICATION_JSON).content(body);
        }
        return mvc.perform(request).andReturn().getResponse();
    }

    private String entryStatus(String entryId) {
        return jdbc.sql("SELECT status FROM waitlist_entry WHERE waitlist_entry_id = ?::uuid").param(entryId).query(String.class)
                .single();
    }

    @Test
    @DisplayName("R13: la baja de un inscrito ofrece la plaza retenida al primero y aceptarla lo inscribe sin pasar del cupo")
    void acceptingAnEventOfferRegistersWithinCapacity() throws Exception {
        BookingFixture fx = new BookingFixture(jdbc);
        UUID space = fx.space(30);
        fx.policy(space, true, false, 3, 1);
        UUID event = fx.event(space, BookingFixture.at(3, 10), BookingFixture.at(3, 11), 1, 1);
        UUID holder = jdbc.sql("SELECT app_user_id FROM event_registration WHERE event_id = ?").param(event).query(UUID.class).single();
        UUID registration = jdbc.sql("SELECT registration_id FROM event_registration WHERE event_id = ?").param(event)
                .query(UUID.class).single();
        UUID bea = fx.person("user");

        MockHttpServletResponse joined = send("/api/v1/spaces/{s}/waitlist", bea, "{\"event_id\":\"" + event + "\"}", space);
        assertThat(joined.getStatus()).as(joined.getContentAsString()).isEqualTo(201);
        String entry = JSON.readTree(joined.getContentAsString()).path("waitlist_entry_id").asString();
        assertThat(send("/api/v1/spaces/{s}/events/{e}/registrations/{r}/cancel", holder, null, space, event, registration).getStatus())
                .isEqualTo(200);
        await().atMost(Duration.ofSeconds(10)).until(() -> "offered".equals(entryStatus(entry)));

        MockHttpServletResponse accepted = send("/api/v1/spaces/{s}/waitlist/{w}/accept", bea, null, space, entry);

        assertThat(accepted.getStatus()).as(accepted.getContentAsString()).isEqualTo(200);
        JsonNode view = JSON.readTree(accepted.getContentAsString());
        assertThat(view.path("status").asString()).isEqualTo("accepted");
        assertThat(view.path("event_registration_id").isNull()).isFalse();
        assertThat(jdbc.sql("SELECT registered_count || '/' || held_count FROM event WHERE event_id = ?").param(event)
                .query(String.class).single()).isEqualTo("1/0");
        assertThat(jdbc.sql("SELECT app_user_id FROM event_registration WHERE event_id = ? AND status = 'registered'").param(event)
                .query(UUID.class).list()).containsExactly(bea);
    }

    @Test
    @DisplayName("DLT-028: la 11.ª inscripción de una persona en el mismo minuto responde 429 rate_limited con Retry-After")
    void eleventhRegistrationInAMinuteIsRateLimited() throws Exception {
        BookingFixture fx = new BookingFixture(jdbc);
        UUID space = fx.space(30);
        UUID event = fx.event(space, BookingFixture.at(3, 10), BookingFixture.at(3, 11), null, 0);
        // La ventana es el minuto de reloj: si la ráfaga cruza el cambio de minuto, se repite con otra persona.
        for (int attempt = 0; attempt < 2; attempt++) {
            UUID user = fx.person("user");
            Instant began = Instant.now();
            List<Integer> statuses = new ArrayList<>();
            MockHttpServletResponse last = null;
            for (int i = 0; i < 11; i++) {
                last = send("/api/v1/spaces/{s}/events/{e}/registrations", user, null, space, event);
                statuses.add(last.getStatus());
            }
            if (!began.truncatedTo(ChronoUnit.MINUTES).equals(Instant.now().truncatedTo(ChronoUnit.MINUTES))) {
                continue;
            }
            assertThat(statuses.subList(0, 10)).doesNotContain(429);
            assertThat(last.getStatus()).isEqualTo(429);
            assertThat(JSON.readTree(last.getContentAsString()).path("code").asString()).isEqualTo("rate_limited");
            assertThat(Integer.parseInt(last.getHeader("Retry-After"))).isBetween(1, 60);
            return;
        }
        throw new AssertionError("Dos ráfagas seguidas cruzaron el cambio de minuto");
    }
}
