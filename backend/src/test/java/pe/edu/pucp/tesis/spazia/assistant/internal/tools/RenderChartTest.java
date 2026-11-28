package pe.edu.pucp.tesis.spazia.assistant.internal.tools;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import pe.edu.pucp.tesis.spazia.shared.Actor;
import pe.edu.pucp.tesis.spazia.telemetry.IngestFixture;
import tools.jackson.databind.json.JsonMapper;

/** FE-110, SPEC-020 R1 y R2 (T2): render_chart proyecta cada herramienta de la tabla, valida chart-spec.v1 y rechaza lo ajeno. */
@SpringBootTest(properties = "spazia.assistant.provider=scripted")
@ActiveProfiles("test")
@AutoConfigureMockMvc
class RenderChartTest {

    @Autowired
    ToolExecutor executor;
    @Autowired
    JdbcClient jdbc;
    @Autowired
    JsonMapper mapper;
    @Autowired
    MockMvc mvc;

    private UUID user;
    private ToolExecutor.Context ctx;

    @BeforeEach
    void admin() {
        user = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO app_user (app_user_id, issuer, subject, email, display_name, avatar_color, role, status)
                VALUES (:id, 'test', :id::text, :mail, 'Persona', '#445566', 'admin', 'active')""")
                .param("id", user).param("mail", user + "@example.test").update();
        SecurityContextHolder.getContext().setAuthentication(token());
        ctx = new ToolExecutor.Context(user, "admin", null, null);
    }

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("R1: T-11 de ruido con 24 horas en barras da 24 puntos iguales al resultado y unidad dB(A)")
    void hourlyNoiseProfileBecomesAValidBarChart() {
        List<Map<String, Object>> hours = IntStream.range(0, 24)
                .mapToObj(h -> Map.<String, Object>of("hour", h, "p10", h, "p50", h + 0.5, "p90", h + 2, "n", 60)).toList();
        String r = result("hourly_profile", Map.of("variable", "noise_db", "unit", "dB(A)", "hours", hours));

        Map<String, Object> chart = chart(List.of(r), "bar");

        assertThat(chart).containsEntry("version", "chart-spec.v1").containsEntry("y_unit", "dB(A)").containsEntry("x_kind", "category");
        List<?> points = (List<?>) series(chart).getFirst().get("points");
        assertThat(points).hasSize(24);
        assertThat(points.get(7)).isEqualTo(List.of("07:00", 7.5));
    }

    @Test
    @DisplayName("R1: cada fila de la tabla de proyecciones produce un gráfico válido con su eje y unidad")
    void everyProjectionRowIsValid() {
        String peaks = result("peak_hours", Map.of("peaks", List.of(Map.of("weekday", 6, "hour", 18, "mean_occupancy", 8.0,
                "occupancy_pct", 40.0, "n", 4))));
        assertThat(chart(List.of(peaks), "line")).containsEntry("y_unit", "%");
        String summary = result("summarize_variable", Map.of("unit", "°C", "chart_data", Map.of("series",
                List.of(Map.of("ts", "2026-11-01T05:00:00Z", "value", 21.5), Map.of("ts", "2026-11-01T06:00:00Z", "value", 22.0)))));
        assertThat(chart(List.of(summary), "area")).containsEntry("x_kind", "time");
        String compare = result("compare_periods", Map.of("unit", "°C", "a", Map.of("from", "2026-11-01", "mean", 20.0),
                "b", Map.of("from", "2026-11-08", "mean", 22.0)));
        assertThat(series(chart(List.of(compare), "bar"))).hasSize(2);
        String heat = result("hourly_profile", Map.of("unit", "dB(A)", "hours", List.of(), "chart_data", Map.of("heatmap",
                List.of(Map.of("weekday", 1, "hour", 8, "p50", 50.0), Map.of("weekday", 2, "hour", 8, "p50", 52.0)))));
        assertThat(series(chart(List.of(heat), "heatmap"))).extracting(s -> s.get("name")).containsExactly("Lunes", "Martes");
        String indicator = result("get_indicator", Map.of("indicator_name", "IUV máximo diario", "unit", "UV",
                "indicators", List.of(Map.of("day", "2026-11-01", "value", 9.0)), "chart_data", Map.of("timezone", "America/Lima")));
        Map<String, Object> daily = chart(List.of(indicator), "bar");
        assertThat(((List<?>) series(daily).getFirst().get("points")).getFirst()).isEqualTo(List.of("2026-11-01T00:00:00-05:00", 9.0));
        String stats = result("reservation_stats", Map.of("unit", "%", "groups", List.of(Map.of("key", "2026-11-01",
                "indicators", List.of(Map.of("day", "2026-11-01", "value", 75.0)))), "chart_data", Map.of("timezone", "America/Lima")));
        assertThat(chart(List.of(stats), "line")).containsEntry("x_kind", "time");
        String quality = result("data_quality", Map.of("completeness", 0.95));
        assertThat(((List<?>) series(chart(List.of(quality), "bar")).getFirst().get("points")).getFirst())
                .isEqualTo(List.of("Completitud", 95.0));
    }

    @Test
    @DisplayName("R2: resultado de otra conversación, herramienta no graficable, tipo no admitido y mezcla incompatible")
    void rejectsWithToolErrorsAndNoChart() {
        String profile = result("hourly_profile", Map.of("unit", "dB(A)", "hours", List.of(Map.of("hour", 1, "p50", 1, "p90", 2))));
        ToolExecutor.Context otherConversation = new ToolExecutor.Context(user, "admin", UUID.randomUUID(), null);
        assertThat(executor.execute(otherConversation, "render_chart", input(List.of(profile), "bar")).error())
                .isEqualTo("result_not_found");
        String nodes = result("node_status", Map.of("nodes", List.of()));
        assertThat(error(List.of(nodes), "bar")).isEqualTo("not_chartable");
        assertThat(error(List.of(profile), "scatter")).isEqualTo("chart_type_not_supported");
        String peaks = result("peak_hours", Map.of("peaks", List.of(Map.of("weekday", 1, "hour", 1, "occupancy_pct", 5.0))));
        assertThat(error(List.of(profile, peaks), "bar")).isEqualTo("incompatible_results");
    }

    @Test
    @DisplayName("La consulta guiada de horas concurridas trae su gráfico (antes salía vacío por citar result_id)")
    void guidedPeakHoursComesWithAChart() throws Exception {
        IngestFixture fx = new IngestFixture(jdbc);
        UUID space = fx.space();
        UUID zone = fx.zone(space);
        Instant hour = Instant.now().minus(2, ChronoUnit.DAYS).truncatedTo(ChronoUnit.HOURS);
        jdbc.sql("INSERT INTO occupancy_hour (space_id, zone_id, hour, mean, max, n_valid, n_expected) VALUES (?, ?, ?, 4, 6, 60, 60)")
                .param(space).param(zone).param(java.sql.Timestamp.from(hour)).update();

        String body = mvc.perform(post("/api/v1/assistant/guided-queries/peak_hours").with(authentication(token()))
                        .header("Origin", "http://localhost:5173").header("X-CSRF-Token", "t").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"space_id\":\"" + space + "\"}"))
                .andReturn().getResponse().getContentAsString();

        Map<String, Object> response = mapper.readValue(body, Map.class);
        assertThat(response.get("chart")).isInstanceOf(Map.class);
        Map<?, ?> chart = (Map<?, ?>) response.get("chart");
        assertThat(chart.get("version")).isEqualTo("chart-spec.v1");
        assertThat(chart.get("y_unit")).isEqualTo("%");
    }

    private UsernamePasswordAuthenticationToken token() {
        return new UsernamePasswordAuthenticationToken(new Actor(user, "admin"), null, List.of(new SimpleGrantedAuthority("ROLE_admin")));
    }

    private String result(String tool, Map<String, Object> data) {
        String id = "r_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        jdbc.sql("""
                INSERT INTO ai_tool_result (result_id, app_user_id, tool, space_ids, data, created_at, expires_at)
                VALUES (?, ?, ?, '{}'::uuid[], ?::jsonb, now(), now() + interval '1 day')""")
                .param(id).param(user).param(tool).param(mapper.writeValueAsString(data)).update();
        return id;
    }

    private static Map<String, Object> input(List<String> ids, String type) {
        return Map.of("result_ids", ids, "chart_type", type);
    }

    private Map<String, Object> chart(List<String> ids, String type) {
        ToolExecutor.Outcome out = executor.execute(ctx, "render_chart", input(ids, type));
        assertThat(out.error()).as("error de render_chart").isNull();
        return out.data();
    }

    private String error(List<String> ids, String type) {
        ToolExecutor.Outcome out = executor.execute(ctx, "render_chart", input(ids, type));
        assertThat(out.data()).isEmpty();
        return out.error();
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> series(Map<String, Object> chart) {
        return new ArrayList<>((List<Map<String, Object>>) chart.get("series"));
    }
}
