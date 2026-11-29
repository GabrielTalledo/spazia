package pe.edu.pucp.tesis.spazia.reporting;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import jakarta.servlet.http.Cookie;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import pe.edu.pucp.tesis.spazia.telemetry.IngestFixture;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * FE-48, FE-47 y FE-111: exportación igual a la fuente y con tope (bajado a 80 filas para probar el 422 sin generar el volumen real),
 * calidad por nodo, estadísticas de reservas iguales al registro y alcance 403/404.
 */
@SpringBootTest(properties = "spazia.reports.export-max-rows=80")
@AutoConfigureMockMvc
class ReportingApiTest {

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcClient jdbc;

    private final JsonMapper json = JsonMapper.builder().build();

    private UUID user(String role, UUID... assigned) {
        UUID user = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO app_user (app_user_id, issuer, subject, email, display_name, avatar_color, role, status)
                VALUES (:u, 'test', :u::text, :email, 'Persona', '#112233', :role, 'active')
                """).param("u", user).param("email", user + "@example.org").param("role", role).update();
        for (UUID space : assigned) {
            jdbc.sql("INSERT INTO space_assignment (app_user_id, space_id) VALUES (?, ?)").param(user).param(space).update();
        }
        return user;
    }

    private String session(UUID user) throws Exception {
        String token = UUID.randomUUID().toString();
        byte[] hash = MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8));
        jdbc.sql("""
                INSERT INTO user_session (token_hash, app_user_id, idle_expires_at, absolute_expires_at, mfa_verified, ip_trunc, user_agent)
                VALUES (:h, :u, now() + interval '1 hour', now() + interval '8 hours', false, '10.0.0.0', 'prueba')
                """).param("h", hash).param("u", user).update();
        return token;
    }

    private MockHttpServletResponse call(String path, String token) throws Exception {
        return mvc.perform(get(path).cookie(new Cookie("__Host-session", token))).andReturn().getResponse();
    }

    private void reservation(UUID space, UUID user, String status, Instant start) {
        UUID slot = UUID.randomUUID();
        jdbc.sql("INSERT INTO calendar_slot (calendar_slot_id, space_id, slot, kind, status) VALUES (?, ?, tstzrange(?, ?), 'reservation', ?)")
                .param(slot).param(space).param(java.time.OffsetDateTime.ofInstant(start, java.time.ZoneOffset.UTC))
                .param(java.time.OffsetDateTime.ofInstant(start.plus(1, ChronoUnit.HOURS), java.time.ZoneOffset.UTC))
                .param("cancelled".equals(status) ? "cancelled" : "active").update();
        // ck_reservation_released (DPR-082): una reserva liberada lleva fecha y motivo.
        boolean released = "released".equals(status);
        var ends = java.time.OffsetDateTime.ofInstant(start.plus(1, ChronoUnit.HOURS), java.time.ZoneOffset.UTC);
        jdbc.sql("""
                INSERT INTO reservation (reservation_id, space_id, calendar_slot_id, app_user_id, status, starts_at, ends_at, party_size,
                    released_at, release_reason)
                VALUES (gen_random_uuid(), ?, ?, ?, ?, ?, ?, 2, ?, ?)
                """).param(space).param(slot).param(user).param(status)
                .param(java.time.OffsetDateTime.ofInstant(start, java.time.ZoneOffset.UTC))
                .param(ends)
                .param(new org.springframework.jdbc.core.SqlParameterValue(java.sql.Types.TIMESTAMP_WITH_TIMEZONE, released ? ends : null))
                .param(new org.springframework.jdbc.core.SqlParameterValue(java.sql.Types.VARCHAR, released ? "closure" : null)).update();
    }

    @Test
    @DisplayName("CSV y Excel de lecturas suman lo mismo que reading_minute en [from, to); fuera de alcance 403 y no visible 404")
    void exportEqualsSource() throws Exception {
        IngestFixture fx = new IngestFixture(jdbc);
        UUID space = fx.space(1);
        UUID node = fx.node(space);
        Instant from = Instant.now().minus(3, ChronoUnit.HOURS).truncatedTo(ChronoUnit.HOURS);
        for (int i = 0; i < 90; i++) {
            jdbc.sql("INSERT INTO reading_minute (space_id, variable_id, ts, mean, min, max, n, node_id, msg_id) VALUES (?, 1, ?, ?, ?, ?, 4, ?, ?)")
                    .param(space).param(java.time.OffsetDateTime.ofInstant(from.plus(i, ChronoUnit.MINUTES), java.time.ZoneOffset.UTC))
                    .param(20.1f + i * 0.07f).param(19.9f + i * 0.07f).param(20.4f + i * 0.07f).param(node).param(UUID.randomUUID()).update();
        }
        Instant to = from.plus(60, ChronoUnit.MINUTES);
        double expected = jdbc.sql("SELECT mean FROM reading_minute WHERE space_id = ? AND ts >= ? AND ts < ?").param(space)
                .param(java.time.OffsetDateTime.ofInstant(from, java.time.ZoneOffset.UTC))
                .param(java.time.OffsetDateTime.ofInstant(to, java.time.ZoneOffset.UTC))
                .query((rs, i) -> Double.parseDouble(Float.toString(rs.getFloat(1)))).list().stream().mapToDouble(Double::doubleValue).sum();
        String token = session(user("operator", space));
        String base = "/api/v1/spaces/" + space + "/export?dataset=readings&from=" + from + "&to=" + to;

        MockHttpServletResponse csv = call(base + "&format=csv", token);
        assertThat(csv.getStatus()).isEqualTo(200);
        assertThat(csv.getHeader("Content-Disposition")).startsWith("attachment");
        List<String> lines = csv.getContentAsString(StandardCharsets.UTF_8).lines().toList();
        assertThat(lines.get(0)).isEqualTo("ts,variable,unit,mean,min,max,n");
        assertThat(lines).hasSize(61);
        double csvSum = lines.subList(1, lines.size()).stream().mapToDouble(l -> Double.parseDouble(l.split(",")[3])).sum();
        assertThat(csvSum).isCloseTo(expected, within(1e-6));

        MockHttpServletResponse xlsx = call(base + "&format=xlsx", token);
        assertThat(xlsx.getStatus()).isEqualTo(200);
        assertThat(sheetColumnSum(xlsx.getContentAsByteArray(), "D")).isCloseTo(expected, within(1e-6));

        MockHttpServletResponse tooMany = call("/api/v1/spaces/" + space + "/export?dataset=readings&format=csv&granularity=minute&from="
                + from + "&to=" + from.plus(90, ChronoUnit.MINUTES), token);
        assertThat(tooMany.getStatus()).isEqualTo(422);
        assertThat(tooMany.getContentAsString(StandardCharsets.UTF_8)).contains("90 filas").contains("80");

        UUID other = fx.space(1);
        assertThat(call("/api/v1/spaces/" + other + "/export?dataset=readings&format=csv", token).getStatus()).isEqualTo(403);
        assertThat(call("/api/v1/spaces/" + UUID.randomUUID() + "/export?dataset=readings&format=csv", token).getStatus()).isEqualTo(404);
    }

    private static double sheetColumnSum(byte[] xlsx, String column) throws Exception {
        java.nio.file.Path file = java.nio.file.Files.createTempFile("export", ".xlsx");
        java.nio.file.Files.write(file, xlsx);
        try (java.util.zip.ZipFile zip = new java.util.zip.ZipFile(file.toFile())) {
            ZipEntry e = zip.stream().filter(z -> z.getName().startsWith("xl/worksheets/sheet")).findFirst().orElseThrow();
            String xml = new String(zip.getInputStream(e).readAllBytes(), StandardCharsets.UTF_8);
            Matcher m = Pattern.compile("<c r=\"" + column + "(\\d+)\"([^>]*)><v>([^<]+)</v>").matcher(xml);
            double sum = 0;
            while (m.find()) {
                if (!m.group(2).contains("t=\"s\"") && Integer.parseInt(m.group(1)) > 1) {
                    sum += Double.parseDouble(m.group(3));
                }
            }
            return sum;
        } finally {
            java.nio.file.Files.deleteIfExists(file);
        }
    }

    @Test
    @DisplayName("Estadísticas de reservas iguales al registro; la persona usuaria solo cuenta las suyas y sin indicadores")
    void reservationStatsEqualRegister() throws Exception {
        UUID space = new IngestFixture(jdbc).space(1);
        UUID ana = user("user");
        UUID bea = user("user");
        Instant base = Instant.now().minus(5, ChronoUnit.DAYS).truncatedTo(ChronoUnit.HOURS);
        String[] states = {"completed", "cancelled", "no_show", "completed", "confirmed", "cancelled", "released"};
        for (int i = 0; i < states.length; i++) {
            reservation(space, i % 2 == 0 ? ana : bea, states[i], base.plus(i * 2L, ChronoUnit.HOURS));
        }
        String range = "?from=" + base.minus(1, ChronoUnit.DAYS) + "&to=" + Instant.now();
        JsonNode staff = json.readTree(call("/api/v1/spaces/" + space + "/reservation-stats" + range, session(user("operator", space)))
                .getContentAsString(StandardCharsets.UTF_8));
        Map<String, Long> register = new java.util.HashMap<>();
        jdbc.sql("SELECT status, count(*) FROM reservation WHERE space_id = ? GROUP BY status").param(space)
                .query((rs, i) -> register.put(rs.getString(1), rs.getLong(2))).list();
        assertThat(staff.get("total").asInt()).isEqualTo(register.values().stream().mapToLong(Long::longValue).sum());
        register.forEach((s, n) -> assertThat(staff.get("by_state").get(s).asLong()).as(s).isEqualTo(n));
        assertThat(staff.get("by_weekday").size()).isEqualTo(7);

        JsonNode own = json.readTree(call("/api/v1/spaces/" + space + "/reservation-stats" + range, session(ana))
                .getContentAsString(StandardCharsets.UTF_8));
        long anaCount = jdbc.sql("SELECT count(*) FROM reservation WHERE space_id = ? AND app_user_id = ?").param(space).param(ana)
                .query(Long.class).single();
        assertThat(own.get("total").asLong()).isEqualTo(anaCount);
        assertThat(own.get("indicators").size()).isZero();
    }

    @Test
    @DisplayName("Meta con umbrales en orden inverso al sentido responde 422; en orden, 200 con semáforo sin valor")
    void goalOrderIsValidated() throws Exception {
        UUID space = new IngestFixture(jdbc).space(1);
        String token = session(user("operator", space));
        String path = "/api/v1/spaces/" + space + "/indicator-goals/IND-22";
        var bad = mvc.perform(put(path).cookie(new Cookie("__Host-session", token)).header("Origin", "http://localhost:5173").header("X-CSRF-Token", "t")
                .contentType(MediaType.APPLICATION_JSON).content("{\"direction\":\"higher_is_better\",\"warn_value\":80,\"alert_value\":95}"))
                .andReturn().getResponse();
        assertThat(bad.getStatus()).isEqualTo(422);
        var ok = mvc.perform(put(path).cookie(new Cookie("__Host-session", token)).header("Origin", "http://localhost:5173").header("X-CSRF-Token", "t")
                .contentType(MediaType.APPLICATION_JSON).content("{\"direction\":\"higher_is_better\",\"warn_value\":95,\"alert_value\":80}"))
                .andReturn().getResponse();
        assertThat(ok.getStatus()).isEqualTo(200);
        assertThat(json.readTree(ok.getContentAsString(StandardCharsets.UTF_8)).get("light").asString()).isIn("none", "red", "amber", "green");
    }

    @Test
    @DisplayName("Calidad por nodo: un hueco de 30 min baja la completitud y aparece en huecos; latencias sin fuente nulas; alcance 403/404")
    void qualityReportsGapsAndScope() throws Exception {
        IngestFixture fx = new IngestFixture(jdbc);
        UUID space = fx.space(1);
        UUID node = fx.node(space);
        Instant now = Instant.now().truncatedTo(ChronoUnit.MINUTES);
        for (int i = 1; i <= 360; i++) {
            if (i > 150 && i <= 180) {
                continue;
            }
            jdbc.sql("INSERT INTO reading_minute (space_id, variable_id, ts, mean, min, max, n, node_id, msg_id) VALUES (?, 1, ?, 20, 20, 20, 4, ?, ?)")
                    .param(space).param(java.time.OffsetDateTime.ofInstant(now.minus(i, ChronoUnit.MINUTES), java.time.ZoneOffset.UTC))
                    .param(node).param(UUID.randomUUID()).update();
        }
        String operator = session(user("operator", space));

        MockHttpServletResponse res = call("/api/v1/spaces/" + space + "/data-quality?window=6h", operator);
        assertThat(res.getStatus()).isEqualTo(200);
        JsonNode body = json.readTree(res.getContentAsString(StandardCharsets.UTF_8));
        assertThat(body).hasSize(1);
        JsonNode q = body.get(0);
        assertThat(q.get("node_id").asString()).isEqualTo(node.toString());
        assertThat(q.get("completeness").asDouble()).isBetween(0.85, 0.95);
        assertThat(q.get("gap_count").asInt()).isGreaterThanOrEqualTo(1);
        assertThat(q.get("gaps").valueStream().anyMatch(g -> Instant.parse(g.get("from").asString()).isBefore(now.minus(150, ChronoUnit.MINUTES))
                && Instant.parse(g.get("to").asString()).isAfter(now.minus(181, ChronoUnit.MINUTES)))).isTrue();
        assertThat(q.get("hop_latency_p95_ms").get("edge").isNull()).isTrue();
        assertThat(call("/api/v1/spaces/" + space + "/data-quality?window=2h", operator).getStatus()).isEqualTo(400);

        assertThat(call("/api/v1/spaces/" + fx.space(1) + "/data-quality", operator).getStatus()).isEqualTo(403);
        assertThat(call("/api/v1/nodes/" + node + "/data-quality", operator).getStatus()).isEqualTo(403);
        String admin = session(user("admin"));
        assertThat(call("/api/v1/nodes/" + node + "/data-quality?window=6h", admin).getStatus()).isEqualTo(200);
        assertThat(call("/api/v1/nodes/" + UUID.randomUUID() + "/data-quality", admin).getStatus()).isEqualTo(404);
    }
}
