package pe.edu.pucp.tesis.spazia.devices.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import jakarta.servlet.http.Cookie;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import pe.edu.pucp.tesis.spazia.devices.RejectReason;
import pe.edu.pucp.tesis.spazia.telemetry.IngestFixture;

/** FE-53 / SPEC-027 R1 a R3: la baja revoca el certificado, rechaza lo que llegue después y conserva la historia de asignaciones. */
@SpringBootTest
@AutoConfigureMockMvc
class NodeDecommissionTest {

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    InMemoryDeviceGateway gateway;

    @Autowired
    MessageProcessor processor;

    @Test
    @DisplayName("R1/R2/R3: certificado revocado, mensajes posteriores rechazados, 409 al repetir y el espacio admite otro nodo")
    void decommissionRevokesAndKeepsHistory() throws Exception {
        IngestFixture fixture = new IngestFixture(jdbc);
        UUID space = fixture.space(1);
        UUID node = fixture.node(space);
        String certificate = (UUID.randomUUID().toString() + UUID.randomUUID()).replace("-", "");
        jdbc.sql("""
                INSERT INTO node_certificate (certificate_id, node_id, status, not_before, not_after, activated_at)
                VALUES (:c, :n, 'active', now() - interval '1 day', now() + interval '300 days', now())
                """).param("c", certificate).param("n", node).update();
        String admin = adminSession();
        assertThat(processor.process(event(node), Map.of(), null).accepted()).isTrue();

        String url = "/api/v1/nodes/" + node + "/decommission";
        MvcResult done = run(post(url), admin, "{\"reason\":\"Equipo dañado\"}");
        assertThat(done.getResponse().getStatus()).isEqualTo(200);
        assertThat(done.getResponse().getContentAsString()).contains("\"status\":\"retired\"").doesNotContain("\"decommissioned_at\":null");
        assertThat(gateway.revoked()).contains(certificate);
        assertThat(jdbc.sql("SELECT status || ':' || revoke_reason FROM node_certificate WHERE certificate_id = ?").param(certificate)
                .query(String.class).single()).isEqualTo("revoked:decommissioned");

        assertThat(processor.process(event(node), Map.of(), null).reason()).isEqualTo(RejectReason.RETIRED);
        assertThat(count("SELECT count(*) FROM node_event WHERE node_id = ?", node)).isEqualTo(1);
        assertThat(run(post(url), admin, "{\"reason\":\"Otra vez\"}").getResponse().getStatus()).isEqualTo(409);

        String assignment = "{\"space_id\":\"" + space + "\"}";
        assertThat(run(put("/api/v1/nodes/" + node + "/assignment"), admin, assignment).getResponse().getStatus()).isEqualTo(409);
        UUID replacement = fixture.node(fixture.space(1));
        assertThat(run(put("/api/v1/nodes/" + replacement + "/assignment"), admin, assignment).getResponse().getStatus()).isEqualTo(200);
        assertThat(count("SELECT count(*) FROM node_assignment WHERE space_id = ?", space)).isEqualTo(2);
        assertThat(count("SELECT count(*) FROM node_assignment WHERE node_id = ? AND upper(valid) IS NOT NULL", node)).isEqualTo(1);
    }

    private long count(String sql, UUID id) {
        return jdbc.sql(sql).param(id).query(Long.class).single();
    }

    private static String event(UUID node) {
        String now = Instant.now().truncatedTo(ChronoUnit.SECONDS).toString();
        return """
                {"node_id":"%s","kind":"event","received_at":%d,"v":1,"msg_id":"%s","sent_at":"%s","config_version":7,
                 "reason":"on_change","code":"sensor_fault","ts":"%s","detail":{}}
                """.formatted(node, System.currentTimeMillis(), IngestFixture.uuid7(), now, now);
    }

    private MvcResult run(MockHttpServletRequestBuilder builder, String token, String body) throws Exception {
        builder.cookie(new Cookie("__Host-session", token)).header("Origin", "http://localhost:5173").header("X-CSRF-Token", "t");
        return mvc.perform(builder.contentType(MediaType.APPLICATION_JSON).content(body)).andReturn();
    }

    private String adminSession() throws Exception {
        UUID user = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO app_user (app_user_id, issuer, subject, email, display_name, avatar_color, role, status)
                VALUES (:u, 'test', :u::text, :email, 'Persona', '#112233', 'admin', 'active')
                """).param("u", user).param("email", user + "@example.org").update();
        String token = UUID.randomUUID().toString();
        byte[] hash = MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8));
        jdbc.sql("""
                INSERT INTO user_session (token_hash, app_user_id, idle_expires_at, absolute_expires_at, mfa_verified, ip_trunc, user_agent)
                VALUES (:h, :u, now() + interval '1 hour', now() + interval '8 hours', true, '10.0.0.0', 'prueba')
                """).param("h", hash).param("u", user).update();
        return token;
    }
}
