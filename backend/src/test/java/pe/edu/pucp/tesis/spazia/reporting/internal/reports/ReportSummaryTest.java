package pe.edu.pucp.tesis.spazia.reporting.internal.reports;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doReturn;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import pe.edu.pucp.tesis.spazia.assistant.internal.model.ModelPort;
import pe.edu.pucp.tesis.spazia.assistant.internal.model.ScriptedModelPort;
import pe.edu.pucp.tesis.spazia.identity.FeatureSwitch;
import pe.edu.pucp.tesis.spazia.identity.FeatureSwitches;
import pe.edu.pucp.tesis.spazia.reporting.Fact;
import pe.edu.pucp.tesis.spazia.reporting.Narration;
import pe.edu.pucp.tesis.spazia.reporting.NarrationRequest;
import pe.edu.pucp.tesis.spazia.reporting.ReportNarrator;
import pe.edu.pucp.tesis.spazia.shared.Actor;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * FE-115, DLT-019, SR-08, SR-12, INV-05, INV-09, INV-15 (SPEC-020 R4 a R8, R12, R13): el resumen con una cifra inventada no se
 * publica, la caché no cobra, publicar rehace el archivo y el reporte se descarga aunque la IA esté apagada o caída.
 */
@SpringBootTest(properties = {"spazia.assistant.provider=scripted", "spazia.scheduling.poll-enabled=false",
        "spazia.reports.worker-enabled=false"})
@ActiveProfiles("test")
@AutoConfigureMockMvc
class ReportSummaryTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String BASE = "/api/v1/spaces/{s}/reports/{r}";
    /** Cada reporte usa un periodo propio: la caché de narraciones se indexa por los hechos, no por el espacio. */
    private static final AtomicInteger PERIODS = new AtomicInteger();

    @Autowired
    MockMvc mvc;
    @Autowired
    JdbcClient jdbc;
    @Autowired
    ReportService service;
    @Autowired
    ReportStore store;
    @Autowired
    ReportStorage storage;
    @Autowired
    ScriptedModelPort model;
    @Autowired
    ReportNarrator narrator;
    @MockitoSpyBean
    FeatureSwitches switches;

    @AfterEach
    void resetScript() {
        model.script(null);
    }

    private void answers(String text) {
        model.script(request -> new ModelPort.ModelResponse(List.of(new ModelPort.Text(text)), ModelPort.StopReason.END_TURN,
                new ModelPort.Usage(20_000, 500, 0, 0), "scripted"));
    }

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

    private UUID person(String role, UUID assignedSpace) {
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO app_user (app_user_id, issuer, subject, email, display_name, avatar_color, role, status)
                VALUES (:id, 'test', :id::text, :mail, 'Persona', '#445566', :role, 'active')
                """).param("id", id).param("mail", id + "@example.test").param("role", role).update();
        if (assignedSpace != null) {
            jdbc.sql("INSERT INTO space_assignment (app_user_id, space_id) VALUES (:u, :s)").param("u", id).param("s", assignedSpace)
                    .update();
        }
        return id;
    }

    private ReportStore.Report ready(UUID space, UUID by) {
        LocalDate from = LocalDate.of(2001, 1, 1).plusWeeks(PERIODS.incrementAndGet());
        UUID id = service.request(space, "custom", from, from.plusDays(6), "csv", List.of("summary"), by).id();
        while (!"ready".equals(store.find(space, id).orElseThrow().status())) {
            assertThat(service.generateNext()).isTrue();
        }
        return store.find(space, id).orElseThrow();
    }

    private MockHttpServletResponse send(MockHttpServletRequestBuilder request, UUID user, String role) throws Exception {
        return mvc.perform(request
                .with(authentication(new UsernamePasswordAuthenticationToken(new Actor(user, role), null,
                        List.of(new SimpleGrantedAuthority("ROLE_" + role)))))
                .header("Origin", "http://localhost:5173").header("X-CSRF-Token", "t")).andReturn().getResponse();
    }

    private static JsonNode json(MockHttpServletResponse response) throws Exception {
        return JSON.readTree(response.getContentAsString(StandardCharsets.UTF_8));
    }

    private BigDecimal spent(UUID space) {
        return jdbc.sql("SELECT coalesce(sum(committed_usd + reserved_usd), 0) FROM ai_space_budget WHERE space_id = :s")
                .param("s", space).query(BigDecimal.class).single();
    }

    private long audits(String action, UUID report) {
        return jdbc.sql("SELECT count(*) FROM audit_log WHERE action = :a AND entity_id::text = :r").param("a", action)
                .param("r", report.toString()).query(Long.class).single();
    }

    @Test
    @DisplayName("R4 a R7: cifra inventada bloquea y no se publica, la caché no cobra, y publicar rehace el archivo con «Resumen»")
    void blockedCachedThenPublished() throws Exception {
        UUID space = space();
        UUID op = person("operator", space);
        ReportStore.Report report = ready(space, op);
        String summary = BASE + "/summary";
        String publish = summary + "/publish";

        answers("Hubo 987654 visitas en el periodo.");
        JsonNode blocked = json(send(post(summary, space, report.id()), op, "operator"));
        assertThat(blocked.path("status").asString()).isEqualTo("blocked");
        assertThat(blocked.path("unverified_count").asInt()).isEqualTo(1);
        assertThat(blocked.path("paragraphs").get(0).path("figures").get(0).path("verified").asBoolean()).isFalse();
        MockHttpServletResponse refused = send(post(publish, space, report.id()), op, "operator");
        assertThat(refused.getStatus()).isEqualTo(409);
        assertThat(refused.getContentAsString()).contains("unverified_figures");

        BigDecimal before = spent(space);
        int calls = model.calls();
        JsonNode cached = json(send(post(summary, space, report.id()), op, "operator"));
        assertThat(cached.path("cached").asBoolean()).isTrue();
        assertThat(spent(space)).isEqualByComparingTo(before).isPositive();
        assertThat(model.calls()).isEqualTo(calls);

        answers("Periodo del " + report.periodStart() + " al " + report.periodEnd() + " sin novedades que atender.");
        MockHttpServletResponse forced = send(post(summary, space, report.id()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"force\":true}"), op, "operator");
        assertThat(json(forced).path("status").asString()).isEqualTo("draft");
        // Instalar un guion reinicia el contador del proveedor de prueba: forzar hace exactamente una llamada.
        assertThat(model.calls()).isEqualTo(1);

        jdbc.sql("UPDATE report_summary SET content_hash = :h WHERE report_id = :r").param("h", "0".repeat(64))
                .param("r", report.id()).update();
        assertThat(send(post(publish, space, report.id()), op, "operator").getContentAsString()).contains("summary_stale");
        send(post(summary, space, report.id()), op, "operator");

        JsonNode published = json(send(post(publish, space, report.id()), op, "operator"));
        assertThat(published.path("status").asString()).isEqualTo("published");
        String file = new String(((ReportStorageConfig.Memory) storage).get(report.objectKey()), StandardCharsets.UTF_8);
        assertThat(file).contains("Resumen").contains("sin novedades que atender");
        assertThat(audits("report.summary_published", report.id())).isEqualTo(1);
        assertThat(send(post(summary, space, report.id()), op, "operator").getContentAsString()).contains("summary_published");
    }

    @Test
    @DisplayName("FE-115: los puntos que no se pueden comprobar se omiten, se publican los demás y sin IA hay lectura por reglas")
    void insightsAreVerifiedAndSurviveWithoutAi() throws Exception {
        UUID space = space();
        UUID op = person("operator", space);
        LocalDate from = LocalDate.of(2003, 1, 1).plusWeeks(PERIODS.incrementAndGet());
        UUID id = service.request(space, "custom", from, from.plusDays(6), "csv", List.of("occupancy"), op).id();
        while (!"ready".equals(store.find(space, id).orElseThrow().status())) {
            assertThat(service.generateNext()).isTrue();
        }
        String summary = BASE + "/summary";
        answers("""
                {"summary": ["Reporte del periodo sin novedades que atender."],
                 "findings": [{"text": "El periodo está cubierto por el reporte.", "facts": ["period"]},
                              {"text": "Hubo 987654 visitas.", "facts": ["period"]},
                              {"text": "La cancha estuvo vacía debido a la lluvia.", "facts": ["period"]}],
                 "conclusions": [{"text": "Conviene mirar la ocupación.", "facts": ["inventado"]}],
                 "recommendations": [{"text": "Revisar los equipos del espacio.", "facts": ["period"]}]}
                """);

        JsonNode first = json(send(post(summary, space, id), op, "operator"));
        assertThat(first.path("status").asString()).isEqualTo("draft");
        assertThat(first.path("insights").path("omitted_count").asInt()).isEqualTo(3);
        assertThat(first.path("insights").path("findings").size()).isEqualTo(1);
        assertThat(first.path("insights").path("findings").get(0).path("basis").get(0).asString()).isEqualTo("Periodo del reporte");
        JsonNode cached = json(send(post(summary, space, id), op, "operator"));
        assertThat(cached.path("cached").asBoolean()).isTrue();
        assertThat(cached.path("insights")).isEqualTo(first.path("insights"));

        send(post(summary + "/publish", space, id), op, "operator");
        String file = new String(((ReportStorageConfig.Memory) storage).get(store.find(space, id).orElseThrow().objectKey()),
                StandardCharsets.UTF_8);
        assertThat(file).contains("Hallazgo: El periodo está cubierto").contains("Recomendación: Revisar").doesNotContain("987654");

        doReturn(false).when(switches).isEnabled(FeatureSwitch.AI_REPORT_SUMMARY);
        int calls = model.calls();
        JsonNode rules = json(send(get(BASE + "/insights", space, id), op, "operator"));
        assertThat(rules.path("findings").size()).isPositive();
        assertThat(rules.path("recommendations").size()).isPositive();
        assertThat(model.calls()).isEqualTo(calls);
        assertThat(send(get(BASE + "/insights", space, id), person("operator", space()), "operator").getStatus()).isIn(403, 404);
        assertThat(send(get(BASE + "/insights", space, id), person("user", null), "user").getStatus()).isIn(403, 404);
    }

    @Test
    @DisplayName("R8, R12, R13, INV-09: con la IA apagada o caída el reporte se descarga, firmado y auditado")
    void downloadSurvivesWithoutAi() throws Exception {
        UUID space = space();
        UUID op = person("operator", space);
        ReportStore.Report report = ready(space, op);

        model.script(request -> {
            throw new ModelPort.ModelUnavailable("caído", null);
        });
        MockHttpServletResponse down = send(post(BASE + "/summary", space, report.id()), op, "operator");
        assertThat(down.getStatus()).isEqualTo(409);
        assertThat(down.getContentAsString()).contains("ai_unavailable");
        assertThat(spent(space)).isEqualByComparingTo(BigDecimal.ZERO);

        doReturn(false).when(switches).isEnabled(FeatureSwitch.AI_REPORT_SUMMARY);
        MockHttpServletResponse off = send(post(BASE + "/summary", space, report.id()), op, "operator");
        assertThat(off.getStatus()).isEqualTo(409);
        assertThat(off.getContentAsString()).contains("ai_disabled");

        MockHttpServletResponse signed = send(get(BASE + "/download", space, report.id()), op, "operator");
        assertThat(signed.getStatus()).isEqualTo(200);
        assertThat(json(signed).path("url").asString()).contains("response-content-disposition=attachment")
                .contains("response-content-type=text%2Fcsv");
        assertThat(Instant.parse(json(signed).path("expires_at").asString()))
                .isBefore(Instant.now().plus(Duration.ofMinutes(15)).plusSeconds(5));
        assertThat(audits("report.exported", report.id())).isEqualTo(1);
    }

    @Test
    @DisplayName("INV-05, INV-15: solo el personal del espacio pide el resumen y el tope del espacio responde 429")
    void scopeAndSpaceCap() throws Exception {
        UUID space = space();
        UUID op = person("operator", space);
        ReportStore.Report report = ready(space, op);
        UUID foreign = person("operator", space());
        UUID user = person("user", null);
        assertThat(send(post(BASE + "/summary", space, report.id()), foreign, "operator").getStatus()).isIn(403, 404);
        assertThat(send(get(BASE + "/summary", space, report.id()), user, "user").getStatus()).isIn(403, 404);

        jdbc.sql("INSERT INTO ai_space_cap (space_id, cap_usd) VALUES (:s, 0)").param("s", space).update();
        int calls = model.calls();
        MockHttpServletResponse capped = send(post(BASE + "/summary", space, report.id()), op, "operator");
        assertThat(capped.getStatus()).isEqualTo(429);
        assertThat(capped.getContentAsString()).contains("space_cap_reached");
        assertThat(capped.getHeader("Retry-After")).isNotNull();
        assertThat(model.calls()).isEqualTo(calls);
    }

    @Test
    @DisplayName("FE-115: la narración de una tarea sin usuario no se atribuye a ningún rol y marca lo que no está en los hechos")
    void taskNarrationHasNoRole() {
        UUID space = space();
        answers("Hay 3 incidencias abiertas y 41 pendientes.");
        LocalDate day = LocalDate.of(2002, 3, 4);
        Narration n = narrator.narrate(new NarrationRequest(NarrationRequest.NarrationKind.DAILY_OPS, space, null,
                UUID.randomUUID().toString(), List.of(new Fact("incidents", "Incidencias abiertas", BigDecimal.valueOf(3), null, null)),
                day, day, false));
        assertThat(n.status()).isEqualTo(Narration.Status.OK);
        assertThat(n.paragraphs().get(0).figures()).extracting(Narration.Figure::verified).containsExactly(true, false);
        assertThat(jdbc.sql("SELECT count(*) FROM ai_question WHERE space_id = :s AND feature = 'daily_ops' AND role IS NULL")
                .param("s", space).query(Long.class).single()).isEqualTo(1);
    }
}
