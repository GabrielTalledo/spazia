package pe.edu.pucp.tesis.spazia.booking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.context.event.EventListener;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.stereotype.Component;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** FE-01, FE-09, FE-22, INV-04: la disponibilidad distingue franjas; un cierre no pisa reservas salvo que avise y las libere una vez. */
@SpringBootTest
@AutoConfigureMockMvc
@Import(ClosureAvailabilityApiTest.Spy.class)
class ClosureAvailabilityApiTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    /** Escucha el evento de cierres para comprobar que se publica una sola vez con las reservas liberadas. */
    @Component
    static class Spy {
        final List<ClosureScheduled> seen = new ArrayList<>();

        @EventListener
        void on(ClosureScheduled e) {
            seen.add(e);
        }
    }

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    Spy spy;

    private MockHttpServletResponse closure(UUID space, UUID staff, Instant from, Instant to, String reason, boolean notify) throws Exception {
        return mvc.perform(post("/api/v1/spaces/{s}/closures", space).with(BookingFixture.as(staff, "admin"))
                .header("Origin", BookingFixture.ORIGIN).header("X-CSRF-Token", "t").contentType(MediaType.APPLICATION_JSON)
                .content("{\"starts_at\":\"%s\",\"ends_at\":\"%s\",\"reason\":\"%s\",\"description\":\"Riego del césped\",\"notify_affected\":%s}"
                        .formatted(from, to, reason, notify))).andReturn().getResponse();
    }

    private JsonNode availability(UUID space, UUID viewer, int daysAhead) throws Exception {
        String date = BookingFixture.at(daysAhead, 0).atZone(BookingFixture.LIMA).toLocalDate().toString();
        MockHttpServletResponse r = mvc.perform(get("/api/v1/spaces/{s}/availability", space).param("date", date)
                .with(BookingFixture.as(viewer, "user"))).andReturn().getResponse();
        assertThat(r.getStatus()).isEqualTo(200);
        return JSON.readTree(r.getContentAsString()).path("slots");
    }

    private static String statusAt(JsonNode slots, Instant start) {
        for (JsonNode s : slots) {
            if (Instant.parse(s.path("starts_at").asString()).equals(start)) {
                return s.path("status").asString();
            }
        }
        return null;
    }

    @Test
    @DisplayName("FE-09 / FE-22: un cierre sobre una reserva activa da 409; con aviso la libera, publica el evento una vez y la franja queda closed")
    void closureNeverOverlapsAReservationUnlessItReleasesIt() throws Exception {
        BookingFixture fx = new BookingFixture(jdbc);
        UUID space = fx.space(10);
        UUID ana = fx.person("user");
        UUID staff = fx.person("admin");
        Instant ten = BookingFixture.at(2, 10);
        MockHttpServletResponse reserved = mvc.perform(post("/api/v1/spaces/{s}/reservations", space)
                .with(BookingFixture.as(ana, "user")).header("Origin", BookingFixture.ORIGIN).header("X-CSRF-Token", "t")
                .contentType(MediaType.APPLICATION_JSON).content(BookingFixture.body(ten, ten.plusSeconds(3600), 3))).andReturn().getResponse();
        assertThat(reserved.getStatus()).isEqualTo(201);
        assertThat(statusAt(availability(space, ana, 2), ten)).isEqualTo("reserved");
        assertThat(statusAt(availability(space, ana, 2), BookingFixture.at(2, 3))).isEqualTo("outside_hours");

        Instant to = ten.plusSeconds(2 * 3600);
        MockHttpServletResponse refused = closure(space, staff, ten, to, "maintenance", false);
        assertThat(refused.getStatus()).isEqualTo(409);
        assertThat(JSON.readTree(refused.getContentAsString()).path("code").asString()).isEqualTo("slot_taken");

        MockHttpServletResponse done = closure(space, staff, ten, to, "maintenance", true);
        assertThat(done.getStatus()).isEqualTo(201);
        assertThat(JSON.readTree(done.getContentAsString()).path("affected_reservations").asInt()).isEqualTo(1);
        assertThat(spy.seen).filteredOn(e -> e.spaceId().equals(space)).singleElement()
                .satisfies(e -> assertThat(e.affectedReservationIds()).hasSize(1));
        assertThat(statusAt(availability(space, ana, 2), ten)).isEqualTo("closed");
        assertThat(jdbc.sql("SELECT status FROM reservation WHERE space_id = ?").param(space).query(String.class).single())
                .isEqualTo("released");
    }
}
