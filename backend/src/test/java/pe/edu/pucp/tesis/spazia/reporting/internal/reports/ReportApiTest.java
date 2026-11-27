package pe.edu.pucp.tesis.spazia.reporting.internal.reports;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import pe.edu.pucp.tesis.spazia.reporting.ReportReady;
import pe.edu.pucp.tesis.spazia.scheduling.ScheduledTaskHandler;
import pe.edu.pucp.tesis.spazia.scheduling.ScheduledTaskHandler.TaskContext;
import pe.edu.pucp.tesis.spazia.shared.Actor;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * CP-14, F-05, FE-73: un reporte programado avisa una sola vez por ventana aunque la primera subida falle y la ventana se repita;
 * el pedido a pedido pasa por la cola y la descarga firma solo con sesión (401 sin ella, 409 si aún no está listo).
 */
@SpringBootTest(properties = {"spazia.scheduling.poll-enabled=false", "spazia.reports.worker-enabled=false"})
@AutoConfigureMockMvc
@RecordApplicationEvents
@Import(ReportApiTest.Flaky.class)
class ReportApiTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String ORIGIN = "http://localhost:5173";

    /** Depósito en memoria que falla la primera subida cuando se le pide (doble del depósito, no del correo). */
    @TestConfiguration
    static class Flaky {

        static final AtomicInteger FAIL_NEXT = new AtomicInteger();

        @Bean
        @Primary
        ReportStorage flakyStorage() {
            ReportStorageConfig.Memory memory = new ReportStorageConfig.Memory();
            return new ReportStorage() {
                @Override
                public void put(String key, byte[] data, String contentType) {
                    if (FAIL_NEXT.getAndUpdate(n -> Math.max(0, n - 1)) > 0) {
                        throw new IllegalStateException("depósito no disponible");
                    }
                    memory.put(key, data, contentType);
                }

                @Override
                public String presignGet(String key, Duration ttl) {
                    return memory.presignGet(key, ttl);
                }
            };
        }
    }

    @Autowired
    MockMvc mvc;
    @Autowired
    JdbcClient jdbc;
    @Autowired
    ReportService service;
    @Autowired
    ApplicationEvents events;
    @Autowired
    @Qualifier("reportTaskHandler")
    ScheduledTaskHandler reportHandler;

    private UUID space() {
        UUID id = UUID.randomUUID();
        String day = "[[\"06:00\",\"22:00\"]]";
        jdbc.sql("""
                INSERT INTO space (space_id, name, slug, kind, capacity, opening_hours, color, public_data_enabled, status)
                VALUES (:s, 'Cancha', :slug, 'court', 20, CAST(:hours AS jsonb), '#112233', false, 'active')
                """).param("s", id).param("slug", id.toString().replace("-", "").substring(0, 10))
                .param("hours", "{\"mon\":%1$s,\"tue\":%1$s,\"wed\":%1$s,\"thu\":%1$s,\"fri\":%1$s,\"sat\":%1$s,\"sun\":%1$s}".formatted(day))
                .update();
        return id;
    }

    private UUID person(String role) {
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO app_user (app_user_id, issuer, subject, email, display_name, avatar_color, role, status)
                VALUES (:id, 'test', :id::text, :mail, 'Persona', '#445566', :role, 'active')
                """).param("id", id).param("mail", id + "@example.test").param("role", role).update();
        return id;
    }

    private static RequestPostProcessor as(UUID user, String role) {
        return authentication(new UsernamePasswordAuthenticationToken(new Actor(user, role), null,
                List.of(new SimpleGrantedAuthority("ROLE_" + role))));
    }

    private long ready(UUID taskRun) {
        return events.stream(ReportReady.class).filter(e -> taskRun.equals(e.taskRunId())).count();
    }

    @Test
    @DisplayName("CP-14: la primera subida falla, el reintento avisa una vez y repetir la ventana no vuelve a avisar")
    void cp14OneNoticePerWindow() throws Exception {
        UUID space = space();
        UUID run = UUID.randomUUID();
        TaskContext ctx = new TaskContext(UUID.randomUUID(), run, Optional.of(space), Instant.now(), 1, java.time.ZoneId.of("America/Lima"),
                Map.of("period", "daily", "format", "xlsx"));
        Flaky.FAIL_NEXT.set(1);
        assertThatThrownBy(() -> reportHandler.run(ctx)).isInstanceOf(IllegalStateException.class);
        assertThat(ready(run)).isZero();
        assertThat(jdbc.sql("SELECT status FROM report WHERE origin_id = :r").param("r", run).query(String.class).single())
                .isEqualTo("failed");
        reportHandler.run(ctx);
        reportHandler.run(ctx);
        assertThat(ready(run)).isEqualTo(1);
        assertThat(jdbc.sql("SELECT count(*) FROM report WHERE origin_id = :r AND status = 'ready'").param("r", run)
                .query(Long.class).single()).isEqualTo(1L);
        ReportReady e = events.stream(ReportReady.class).filter(x -> run.equals(x.taskRunId())).findFirst().orElseThrow();
        assertThat(e.downloadPath()).isEqualTo("/api/v1/spaces/" + space + "/reports/" + e.reportId() + "/download");
    }

    @Test
    @DisplayName("FE-73: el pedido queda en cola (202), la descarga da 409 antes de generarse, 200 después y 401 sin sesión")
    void onDemandAndSignedDownload() throws Exception {
        UUID space = space();
        UUID op = person("operator");
        jdbc.sql("INSERT INTO space_assignment (app_user_id, space_id) VALUES (:u, :s)").param("u", op).param("s", space).update();
        String body = "{\"kind\":\"custom\",\"period_start\":\"2026-11-01\",\"period_end\":\"2026-11-07\",\"format\":\"pdf\","
                + "\"sections\":[\"occupancy\",\"summary\"]}";
        MockHttpServletResponse created = mvc.perform(post("/api/v1/spaces/{s}/reports", space).with(as(op, "operator"))
                .header("Origin", ORIGIN).header("X-CSRF-Token", "t").contentType(MediaType.APPLICATION_JSON).content(body))
                .andReturn().getResponse();
        assertThat(created.getStatus()).isEqualTo(202);
        JsonNode report = JSON.readTree(created.getContentAsString());
        assertThat(report.path("status").asString()).isEqualTo("queued");
        assertThat(report.path("sections").toString()).isEqualTo("[\"summary\",\"occupancy\"]");
        String id = report.path("report_id").asString();
        String download = "/api/v1/spaces/{s}/reports/{r}/download";
        assertThat(mvc.perform(get(download, space, id).with(as(op, "operator"))).andReturn().getResponse().getStatus())
                .isEqualTo(409);
        assertThat(service.generateNext()).isTrue();
        MockHttpServletResponse signed = mvc.perform(get(download, space, id).with(as(op, "operator"))).andReturn().getResponse();
        assertThat(signed.getStatus()).isEqualTo(200);
        assertThat(JSON.readTree(signed.getContentAsString()).path("expires_at").isMissingNode()).isFalse();
        assertThat(mvc.perform(get(download, space, id)).andReturn().getResponse().getStatus()).isEqualTo(401);
    }

    @Autowired
    ReportStore store;

    private ReportStore.Report row(UUID space, String origin, UUID originId, String status) {
        return new ReportStore.Report(UUID.randomUUID(), space, "custom", java.time.LocalDate.now(), java.time.LocalDate.now(), "pdf",
                List.of("summary"), status, null, origin, originId, Instant.now(), null);
    }

    @Test
    @DisplayName("SR-03: el índice único deja un solo reporte por ejecución programada aunque dos réplicas lo inserten")
    void taskReportIsUniquePerRun() {
        UUID space = space();
        UUID run = UUID.randomUUID();
        assertThat(store.insertForTask(row(space, "task", run, "running"))).isTrue();
        assertThat(store.insertForTask(row(space, "task", run, "running"))).isFalse();
        assertThat(jdbc.sql("SELECT count(*) FROM report WHERE origin_kind = 'task' AND origin_id = :r").param("r", run)
                .query(Long.class).single()).isEqualTo(1L);
        assertThat(store.byTaskRun(run)).isPresent();
    }

    @Test
    @DisplayName("SR-04: un reporte a pedido en curso más allá del plazo pasa a fallido; uno reciente no")
    void orphanRunningReportExpires() {
        UUID space = space();
        ReportStore.Report orphan = row(space, "user", UUID.randomUUID(), "running");
        ReportStore.Report fresh = row(space, "user", UUID.randomUUID(), "running");
        store.insert(orphan);
        store.insert(fresh);
        jdbc.sql("UPDATE report SET claimed_at = now() - interval '1 hour' WHERE report_id = :id").param("id", orphan.id()).update();
        jdbc.sql("UPDATE report SET claimed_at = now() WHERE report_id = :id").param("id", fresh.id()).update();
        store.failStaleRunning(Instant.now().minus(Duration.ofMinutes(15)), Instant.now());
        assertThat(store.find(space, orphan.id()).orElseThrow().status()).isEqualTo("failed");
        assertThat(store.find(space, fresh.id()).orElseThrow().status()).isEqualTo("running");
    }
}
