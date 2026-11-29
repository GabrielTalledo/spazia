package pe.edu.pucp.tesis.spazia.assistant.internal.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import pe.edu.pucp.tesis.spazia.assistant.internal.model.ModelPort;
import pe.edu.pucp.tesis.spazia.assistant.internal.model.ScriptedModelPort;
import pe.edu.pucp.tesis.spazia.reporting.Fact;
import pe.edu.pucp.tesis.spazia.reporting.NarrationRequest;
import pe.edu.pucp.tesis.spazia.reporting.ReportNarrator;
import pe.edu.pucp.tesis.spazia.shared.Actor;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** FE-116, SPEC-020 R9, INV-05: el panel de IA cuenta consumo y bloqueos sin mostrar texto alguno y solo lo ve el admin. */
@SpringBootTest(properties = {"spazia.assistant.provider=scripted", "spazia.scheduling.poll-enabled=false"})
@ActiveProfiles("test")
@AutoConfigureMockMvc
class AiUsageNoContentTest {

    @Autowired
    MockMvc mvc;
    @Autowired
    JdbcClient jdbc;
    @Autowired
    ScriptedModelPort model;
    @Autowired
    ReportNarrator narrator;

    @AfterEach
    void resetScript() {
        model.script(null);
    }

    private MockHttpServletResponse send(MockHttpServletRequestBuilder request, String role) throws Exception {
        return mvc.perform(request.with(authentication(new UsernamePasswordAuthenticationToken(new Actor(UUID.randomUUID(), role), null,
                List.of(new SimpleGrantedAuthority("ROLE_" + role)))))).andReturn().getResponse();
    }

    @Test
    @DisplayName("R9: uso, llamadas y bloqueos no devuelven texto del usuario ni del modelo; un operator recibe 403")
    void metadataOnly() throws Exception {
        UUID space = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO space (space_id, name, slug, kind, capacity, opening_hours, color, public_data_enabled, status)
                VALUES (:s, 'Cancha del panel', :slug, 'court', 10, CAST(:hours AS jsonb), '#112233', false, 'active')
                """).param("s", space).param("slug", space.toString().replace("-", "").substring(0, 10))
                .param("hours", "{\"mon\":%1$s,\"tue\":%1$s,\"wed\":%1$s,\"thu\":%1$s,\"fri\":%1$s,\"sat\":%1$s,\"sun\":%1$s}"
                        .formatted("[[\"06:00\",\"22:00\"]]"))
                .update();
        model.script(r -> new ModelPort.ModelResponse(List.of(new ModelPort.Text("Texto reservado del modelo con 778899 casos.")),
                ModelPort.StopReason.END_TURN, new ModelPort.Usage(20_000, 500, 0, 0), "scripted"));
        LocalDate today = LocalDate.now(ZoneId.of("America/Lima"));
        narrator.narrate(new NarrationRequest(NarrationRequest.NarrationKind.DAILY_OPS, space, null, UUID.randomUUID().toString(),
                List.of(new Fact("note", "Nota del operador", null, null, "Dato privado del hecho")), today, today, false));

        String range = "from=" + today.minusDays(1) + "&to=" + today;
        List<String> routes = List.of("/api/v1/assistant/usage?group_by=space&space_id=" + space + "&" + range,
                "/api/v1/assistant/calls?space_id=" + space, "/api/v1/assistant/blocks?limit=200");
        for (String route : routes) {
            MockHttpServletResponse ok = send(get(route), "admin");
            assertThat(ok.getStatus()).as(route).isEqualTo(200);
            assertThat(ok.getContentAsString(StandardCharsets.UTF_8)).doesNotContain("Texto reservado", "778899", "Dato privado",
                    "Nota del operador");
            assertThat(send(get(route), "operator").getStatus()).as(route).isEqualTo(403);
        }

        JsonMapper json = JsonMapper.builder().build();
        JsonNode usage = json.readTree(send(get(routes.get(0)), "admin").getContentAsString(StandardCharsets.UTF_8));
        assertThat(usage.path("groups").get(0).path("label").asString()).isEqualTo("Cancha del panel");
        assertThat(usage.path("totals").path("cost_usd").asDecimal()).isGreaterThan(BigDecimal.ZERO);
        assertThat(send(get(routes.get(1)), "admin").getContentAsString()).contains("daily_ops");
        assertThat(send(get(routes.get(2)), "admin").getContentAsString()).contains("unverified_figure");

        MockHttpServletResponse csv = send(get(routes.get(1)).header("Accept", "text/csv"), "admin");
        assertThat(csv.getContentType()).startsWith("text/csv");
        assertThat(csv.getHeader("Content-Disposition")).startsWith("attachment");
        assertThat(csv.getContentAsString(StandardCharsets.UTF_8)).contains("Función", "Parte diario", "Cancha del panel")
                .doesNotContain(space.toString(), "daily_ops", "Texto reservado", "Dato privado");
        assertThat(send(get(routes.get(1)).header("Accept", "text/csv"), "operator").getStatus()).isEqualTo(403);
        assertThat(List.of("=1+1", "+51", "-2", "@x").stream().map(AiCallsCsv::cell)).allMatch(c -> c.startsWith("'"));
    }
}
