package pe.edu.pucp.tesis.spazia.booking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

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
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * FE-10 (SPEC-025 R1–R4): la inscripción número {@code capacity + 1} se rechaza también con 20 solicitudes simultáneas (20
 * repeticiones, 0 excesos), la repetida da {@code already_registered} y la baja libera el cupo.
 */
@SpringBootTest(properties = "spazia.scheduling.poll-enabled=false")
@AutoConfigureMockMvc
class EventRegistrationApiTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcClient jdbc;

    private MockHttpServletResponse register(UUID space, UUID event, UUID user) throws Exception {
        return mvc.perform(post("/api/v1/spaces/{s}/events/{e}/registrations", space, event).with(BookingFixture.as(user, "user"))
                .header("Origin", BookingFixture.ORIGIN).header("X-CSRF-Token", "t")).andReturn().getResponse();
    }

    private static JsonNode json(MockHttpServletResponse r) throws Exception {
        return JSON.readTree(r.getContentAsString());
    }

    private int registered(UUID event) {
        return jdbc.sql("SELECT registered_count FROM event WHERE event_id = ?").param(event).query(Integer.class).single();
    }

    @Test
    @DisplayName("R1–R2: con cupo 10 y 9 inscritos, de 20 inscripciones simultáneas entra 1 y 19 reciben event_full (20 repeticiones)")
    void twentyConcurrentRegistrationsNeverExceedCapacity() throws Exception {
        BookingFixture fx = new BookingFixture(jdbc);
        UUID space = fx.space(30);
        ExecutorService pool = Executors.newFixedThreadPool(20);
        int excesses = 0;
        try {
            for (int run = 0; run < 20; run++) {
                Instant from = BookingFixture.at(2, 6).plusSeconds(run * 1800L);
                UUID event = fx.event(space, from, from.plusSeconds(1800), 10, 9);
                // Personas nuevas en cada corrida: el límite de DLT-028 (10 por minuto y persona) no debe mezclarse con el cupo.
                List<UUID> people = new ArrayList<>();
                for (int i = 0; i < 20; i++) {
                    people.add(fx.person("user"));
                }
                CountDownLatch start = new CountDownLatch(1);
                List<Future<MockHttpServletResponse>> calls = new ArrayList<>();
                for (UUID person : people) {
                    calls.add(pool.submit(() -> {
                        start.await();
                        return register(space, event, person);
                    }));
                }
                start.countDown();
                int accepted = 0;
                int full = 0;
                List<String> others = new ArrayList<>();
                for (Future<MockHttpServletResponse> call : calls) {
                    MockHttpServletResponse r = call.get();
                    if (r.getStatus() == 201) {
                        accepted++;
                    } else if (r.getStatus() == 409 && "event_full".equals(json(r).path("code").asString())) {
                        full++;
                    } else {
                        others.add(r.getStatus() + " " + r.getContentAsString());
                    }
                }
                int rows = jdbc.sql("SELECT count(*) FROM event_registration WHERE event_id = ? AND status = 'registered'")
                        .param(event).query(Integer.class).single();
                excesses += Math.max(0, rows - 10);
                assertThat(accepted).as("corrida %d: aceptadas", run).isEqualTo(1);
                assertThat(full).as("corrida %d: llenas; otras: %s", run, others).isEqualTo(19);
                assertThat(registered(event)).as("corrida %d: contador", run).isEqualTo(10);
                assertThat(rows).as("corrida %d: inscripciones vigentes", run).isEqualTo(10);
            }
        } finally {
            pool.shutdownNow();
        }
        assertThat(excesses).isZero();
    }

    @Test
    @DisplayName("R3–R4: repetir la inscripción da already_registered sin mover el contador; la baja propia libera el cupo")
    void duplicateIsRejectedAndCancellationFreesTheSeat() throws Exception {
        BookingFixture fx = new BookingFixture(jdbc);
        UUID space = fx.space(30);
        UUID ana = fx.person("user");
        UUID luis = fx.person("user");
        Instant from = BookingFixture.at(3, 9);
        UUID event = fx.event(space, from, from.plusSeconds(3600), 2, 1);

        MockHttpServletResponse first = register(space, event, ana);
        assertThat(first.getStatus()).isEqualTo(201);
        MockHttpServletResponse again = register(space, event, ana);
        assertThat(again.getStatus()).isEqualTo(409);
        assertThat(json(again).path("code").asString()).isEqualTo("already_registered");
        assertThat(registered(event)).isEqualTo(2);
        assertThat(json(register(space, event, luis)).path("code").asString()).isEqualTo("event_full");

        String id = json(first).path("registration_id").asString();
        MockHttpServletResponse cancelled = mvc.perform(post("/api/v1/spaces/{s}/events/{e}/registrations/{r}/cancel", space, event, id)
                .with(BookingFixture.as(ana, "user")).header("Origin", BookingFixture.ORIGIN).header("X-CSRF-Token", "t"))
                .andReturn().getResponse();
        assertThat(json(cancelled).path("status").asString()).isEqualTo("cancelled");
        assertThat(registered(event)).isEqualTo(1);
        assertThat(register(space, event, luis).getStatus()).isEqualTo(201);
    }

    @Test
    @DisplayName("IND-18 / R22: la asistencia declara el máximo medido, el cociente y n; sin capturas, no_measurement con nulos")
    void attendanceDeclaresValueAndNOrNoMeasurement() throws Exception {
        BookingFixture fx = new BookingFixture(jdbc);
        UUID space = fx.space(30);
        UUID admin = fx.person("admin");
        Instant now = Instant.now();
        UUID measured = fx.event(space, now.minusSeconds(3 * 3600), now.minusSeconds(2 * 3600), 10, 4);
        UUID unmeasured = fx.event(space, now.minusSeconds(2 * 3600), now.minusSeconds(3600), 10, 3);
        UUID zone = UUID.randomUUID();
        jdbc.sql("INSERT INTO zone (zone_id, space_id, name, version, polygon_px, active) VALUES (?, ?, 'A', 1, '[]'::jsonb, true)")
                .param(zone).param(space).update();
        int[] counts = {2, 6, 5};
        for (int i = 0; i < counts.length; i++) {
            jdbc.sql("""
                    INSERT INTO occupancy_count (space_id, zone_id, ts, count, quality, config_version, zone_version, node_id, msg_id)
                    VALUES (?, ?, ?, ?, 'ok', 1, 1, gen_random_uuid(), gen_random_uuid())
                    """).param(space).param(zone).param(BookingFixture.utc(now.minusSeconds(3 * 3600 - 600L * (i + 1))))
                    .param(counts[i]).update();
        }

        JsonNode withData = json(mvc.perform(get("/api/v1/spaces/{s}/events/{e}/attendance", space, measured).with(BookingFixture.as(admin, "admin")))
                .andReturn().getResponse());
        assertThat(withData.path("status").asString()).isEqualTo("measured");
        assertThat(withData.path("measured_occupancy").asInt()).isEqualTo(6);
        assertThat(withData.path("n_captures").asInt()).isEqualTo(3);
        assertThat(withData.path("registered_count").asInt()).isEqualTo(4);
        assertThat(withData.path("ratio").decimalValue()).isEqualByComparingTo("1.5");

        JsonNode empty = json(mvc.perform(get("/api/v1/spaces/{s}/events/{e}/attendance", space, unmeasured).with(BookingFixture.as(admin, "admin")))
                .andReturn().getResponse());
        assertThat(empty.path("status").asString()).isEqualTo("no_measurement");
        assertThat(empty.path("measured_occupancy").isNull()).isTrue();
        assertThat(empty.path("ratio").isNull()).isTrue();
        assertThat(empty.path("n_captures").asInt()).isZero();
    }
}
