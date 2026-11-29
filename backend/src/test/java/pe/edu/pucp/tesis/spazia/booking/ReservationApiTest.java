package pe.edu.pucp.tesis.spazia.booking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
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
 * RF-10, INV-04, X-10, CP-07: reservas con política, cancelación con plazo y liberación inmediata, y exactamente una ganadora entre
 * 20 solicitudes simultáneas por la misma franja (se repite en tres corridas).
 */
@SpringBootTest
@AutoConfigureMockMvc
class ReservationApiTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcClient jdbc;

    private MockHttpServletResponse reserve(UUID space, UUID user, String role, Instant from, Instant to, int party) throws Exception {
        return mvc.perform(post("/api/v1/spaces/{s}/reservations", space).with(BookingFixture.as(user, role))
                .header("Origin", BookingFixture.ORIGIN).header("X-CSRF-Token", "t").contentType(MediaType.APPLICATION_JSON)
                .content(BookingFixture.body(from, to, party))).andReturn().getResponse();
    }

    private MockHttpServletResponse cancel(UUID space, String reservation, UUID user, String role) throws Exception {
        return mvc.perform(post("/api/v1/spaces/{s}/reservations/{r}/cancel", space, reservation).with(BookingFixture.as(user, role))
                .header("Origin", BookingFixture.ORIGIN).header("X-CSRF-Token", "t")).andReturn().getResponse();
    }

    private static JsonNode json(MockHttpServletResponse r) throws Exception {
        return JSON.readTree(r.getContentAsString());
    }

    @Test
    @DisplayName("CP-07 / INV-04: 20 solicitudes simultáneas por la misma franja dejan exactamente una reserva y 19 con 409 slot_taken (3 corridas)")
    void cp07TwentyConcurrentRequestsOneWinner() throws Exception {
        BookingFixture fx = new BookingFixture(jdbc);
        UUID space = fx.space(30);
        List<UUID> people = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            people.add(fx.person("user"));
        }
        ExecutorService pool = Executors.newFixedThreadPool(20);
        try {
            for (int run = 0; run < 3; run++) {
                Instant from = BookingFixture.at(2 + run, 8);
                Instant to = from.plusSeconds(3600);
                CountDownLatch start = new CountDownLatch(1);
                List<Future<MockHttpServletResponse>> calls = new ArrayList<>();
                for (UUID person : people) {
                    calls.add(pool.submit(() -> {
                        start.await();
                        return reserve(space, person, "user", from, to, 4);
                    }));
                }
                start.countDown();
                int created = 0;
                int conflicts = 0;
                List<String> others = new ArrayList<>();
                for (Future<MockHttpServletResponse> call : calls) {
                    MockHttpServletResponse r = call.get();
                    if (r.getStatus() == 201) {
                        created++;
                    } else if (r.getStatus() == 409 && "slot_taken".equals(json(r).path("code").asString())) {
                        conflicts++;
                    } else {
                        others.add(r.getStatus() + " " + r.getContentAsString());
                    }
                }
                assertThat(created).as("corrida %d: creadas", run).isEqualTo(1);
                assertThat(conflicts).as("corrida %d: conflictos; otros: %s", run, others).isEqualTo(19);
                assertThat(jdbc.sql("SELECT count(*) FROM calendar_slot WHERE space_id = ? AND status = 'active' AND lower(slot) = ?")
                        .param(space).param(java.time.OffsetDateTime.ofInstant(from, java.time.ZoneOffset.UTC)).query(Integer.class)
                        .single()).isEqualTo(1);
            }
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    @DisplayName("FE-02 / FE-08: la política se valida en el servidor con su motivo estable y la cancelación libera la franja al instante")
    void policyIsEnforcedAndCancellationFreesTheSlot() throws Exception {
        BookingFixture fx = new BookingFixture(jdbc);
        UUID space = fx.space(10);
        UUID ana = fx.person("user");
        UUID luis = fx.person("user");
        Instant ten = BookingFixture.at(3, 10);

        assertThat(json(reserve(space, ana, "user", ten, ten.plusSeconds(30 * 60), 2)).path("code").asString()).isEqualTo("policy_duration");
        assertThat(json(reserve(space, ana, "user", BookingFixture.at(3, 23), BookingFixture.at(3, 23).plusSeconds(3600), 2)).path("code").asString())
                .isEqualTo("outside_hours");
        assertThat(json(reserve(space, ana, "user", BookingFixture.at(40, 10), BookingFixture.at(40, 11), 2)).path("code").asString())
                .isEqualTo("policy_advance");
        assertThat(reserve(space, ana, "user", ten, ten.plusSeconds(3600), 11).getStatus()).isEqualTo(400);

        MockHttpServletResponse ok = reserve(space, ana, "user", ten, ten.plusSeconds(3600), 2);
        assertThat(ok.getStatus()).isEqualTo(201);
        assertThat(json(reserve(space, ana, "user", BookingFixture.at(3, 14), BookingFixture.at(3, 15), 2)).path("code").asString())
                .isEqualTo("policy_max_daily");
        assertThat(json(reserve(space, luis, "user", ten, ten.plusSeconds(3600), 2)).path("code").asString()).isEqualTo("slot_taken");

        String id = json(ok).path("reservation_id").asString();
        assertThat(cancel(space, id, luis, "user").getStatus()).isEqualTo(403);
        MockHttpServletResponse cancelled = cancel(space, id, ana, "user");
        assertThat(cancelled.getStatus()).isEqualTo(200);
        assertThat(json(cancelled).path("status").asString()).isEqualTo("cancelled");
        assertThat(reserve(space, luis, "user", ten, ten.plusSeconds(3600), 2).getStatus()).isEqualTo(201);
        assertThat(json(mvc.perform(get("/api/v1/me/reservations").with(BookingFixture.as(ana, "user"))).andReturn().getResponse())
                .path("items").size()).isEqualTo(1);
    }

    @Test
    @DisplayName("FE-03: pasado el plazo, el usuario no cancela (409 cancel_deadline_passed) pero el operador sí")
    void cancellationDeadlineBindsOnlyTheUser() throws Exception {
        BookingFixture fx = new BookingFixture(jdbc);
        UUID space = fx.space(10);
        UUID ana = fx.person("user");
        UUID staff = fx.person("admin");
        Instant from = BookingFixture.at(1, 10);
        mvc.perform(put("/api/v1/spaces/{s}/booking-policy", space).with(BookingFixture.as(staff, "admin"))
                .header("Origin", BookingFixture.ORIGIN).header("X-CSRF-Token", "t").contentType(MediaType.APPLICATION_JSON)
                .content("{\"slot_minutes\":60,\"min_minutes\":60,\"max_minutes\":120,\"max_advance_days\":14,\"max_active_per_user\":3,"
                        + "\"cancel_deadline_minutes\":2880,\"no_show_release_minutes\":15,\"waitlist_enabled\":false}"))
                .andReturn();
        String id = json(reserve(space, ana, "user", from, from.plusSeconds(3600), 2)).path("reservation_id").asString();
        MockHttpServletResponse late = cancel(space, id, ana, "user");
        assertThat(late.getStatus()).isEqualTo(409);
        assertThat(json(late).path("code").asString()).isEqualTo("cancel_deadline_passed");
        assertThat(cancel(space, id, staff, "admin").getStatus()).isEqualTo(200);
    }

    @Test
    @DisplayName("SPEC-028 T-23: un motivo de cancelación que no es texto se rechaza con 400 y su campo; uno de texto se acepta")
    void cancellationReasonMustBeText() throws Exception {
        BookingFixture fx = new BookingFixture(jdbc);
        UUID space = fx.space(10);
        UUID ana = fx.person("user");
        UUID staff = fx.person("admin");
        Instant from = BookingFixture.at(4, 10);
        String id = json(reserve(space, ana, "user", from, from.plusSeconds(3600), 2)).path("reservation_id").asString();
        for (String bad : List.of("{\"reason\":42}", "{\"reason\":{\"text\":\"x\"}}", "{\"reason\":null}")) {
            MockHttpServletResponse r = mvc.perform(post("/api/v1/spaces/{s}/reservations/{r}/cancel", space, id)
                    .with(BookingFixture.as(staff, "admin")).header("Origin", BookingFixture.ORIGIN).header("X-CSRF-Token", "t")
                    .contentType(MediaType.APPLICATION_JSON).content(bad)).andReturn().getResponse();
            assertThat(r.getStatus()).as(bad).isEqualTo(400);
            assertThat(r.getContentType()).startsWith("application/problem+json");
            assertThat(r.getContentAsString()).contains("reason");
        }
        MockHttpServletResponse ok = mvc.perform(post("/api/v1/spaces/{s}/reservations/{r}/cancel", space, id)
                .with(BookingFixture.as(staff, "admin")).header("Origin", BookingFixture.ORIGIN).header("X-CSRF-Token", "t")
                .contentType(MediaType.APPLICATION_JSON).content("{\"reason\":\"Mantenimiento del drenaje\"}")).andReturn().getResponse();
        assertThat(ok.getStatus()).isEqualTo(200);
    }
}
