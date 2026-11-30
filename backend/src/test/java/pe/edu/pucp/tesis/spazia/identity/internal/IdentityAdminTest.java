package pe.edu.pucp.tesis.spazia.identity.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import jakarta.servlet.http.Cookie;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.support.TransactionTemplate;
import pe.edu.pucp.tesis.spazia.audit.AuditTrail;
import tools.jackson.databind.json.JsonMapper;

/** Matriz de roles PV-07(a), revocación (R10), restricciones de cuentas de prueba (SD-11), orden de sesiones de prueba y preferencias. */
@SpringBootTest
@AutoConfigureMockMvc
class IdentityAdminTest {

    @Autowired
    MockMvc mvc;
    @Autowired
    JdbcClient jdbc;
    @Autowired
    JsonMapper mapper;
    @Autowired
    SessionService sessions;
    @Autowired
    TotpService totp;
    @Autowired
    AuditTrail audit;
    @Autowired
    TransactionTemplate tx;
    @Autowired
    IdentityProperties props;

    private record Person(UUID id, String token) {
    }

    private Person person(String role, boolean mfa) throws Exception {
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO app_user (app_user_id, issuer, subject, email, display_name, avatar_color, role, status)
                VALUES (:u, 'test', :u::text, :email, 'Persona', '#112233', :role, 'active')
                """).param("u", id).param("email", id + "@example.org").param("role", role).update();
        String token = UUID.randomUUID().toString();
        jdbc.sql("""
                INSERT INTO user_session (token_hash, app_user_id, idle_expires_at, absolute_expires_at, mfa_verified, ip_trunc, user_agent)
                VALUES (:h, :u, now() + interval '1 hour', now() + interval '8 hours', :m, '10.0.0.0', 'prueba')
                """).param("h", MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8))).param("u", id).param("m", mfa).update();
        return new Person(id, token);
    }

    private MockHttpServletRequestBuilder as(MockHttpServletRequestBuilder b, Person p) {
        return b.cookie(new Cookie("__Host-session", p.token())).header("Origin", "http://localhost:5173").header("X-CSRF-Token", "t")
                .contentType(MediaType.APPLICATION_JSON);
    }

    private int status(MockHttpServletRequestBuilder b) throws Exception {
        return mvc.perform(b).andReturn().getResponse().getStatus();
    }

    @Test
    @DisplayName("PV-07(a) y R10: user y operator reciben 403 en administración; el admin cambia el rol y la sesión del afectado muere (401)")
    void roleMatrixAndRevocation() throws Exception {
        Person user = person("user", false);
        Person operator = person("operator", false);
        Person admin = person("admin", true);
        Person target = person("user", false);
        assertThat(status(as(get("/api/v1/users"), user))).isEqualTo(403);
        assertThat(status(as(get("/api/v1/users"), operator))).isEqualTo(403);
        assertThat(status(as(get("/api/v1/allowed-domains"), operator))).isEqualTo(403);
        assertThat(status(as(get("/api/v1/users"), admin))).isEqualTo(200);
        assertThat(status(as(patch("/api/v1/users/" + target.id()).content("{\"role\":\"admin\"}"), user))).isEqualTo(403);
        assertThat(status(as(get("/api/v1/me"), target))).isEqualTo(200);
        assertThat(status(as(patch("/api/v1/users/" + target.id()).content("{\"role\":\"operator\"}"), admin))).isEqualTo(200);
        assertThat(status(as(get("/api/v1/me"), target))).isEqualTo(401);
        assertThat(status(as(patch("/api/v1/users/" + target.id()).content("{\"inventado\":1}"), admin))).isEqualTo(400);
        assertThat(status(as(put("/api/v1/users/" + operator.id() + "/space-assignments").content("{\"space_ids\":[]}"), admin))).isEqualTo(200);
    }

    @Test
    @DisplayName("SD-11: la base impide una cuenta de prueba con otro emisor y una sesión de prueba de más de 2 h")
    void testAccountConstraints() throws Exception {
        UUID id = UUID.randomUUID();
        assertThatThrownBy(() -> jdbc.sql("""
                INSERT INTO app_user (app_user_id, issuer, subject, email, display_name, avatar_color, role, status, is_test_account)
                VALUES (?, 'otro', 's', 'x@example.org', 'X', '#000000', 'user', 'active', true)
                """).param(id).update()).isInstanceOf(DataIntegrityViolationException.class);
        Person p = person("user", false);
        assertThatThrownBy(() -> jdbc.sql("""
                INSERT INTO user_session (token_hash, app_user_id, idle_expires_at, absolute_expires_at, mfa_verified, ip_trunc, user_agent, is_test)
                VALUES (?, ?, now() + interval '1 hour', now() + interval '3 hours', false, '10.0.0.0', 'x', true)
                """).param(new byte[] {1, 2, 3}).param(p.id()).update()).isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    @DisplayName("ADR-0011: la orden emite una sesión de prueba por rol, válida y de ≤2 h, en archivos")
    void testSessionOrder(@TempDir Path dir) throws Exception {
        new TestSessionOrder(jdbc, tx, sessions, totp, audit, props).issue(dir);
        var node = mapper.readTree(Files.readString(dir.resolve("operator.json")));
        Person operator = new Person(UUID.fromString(node.path("user_id").asString()), node.path("session").asString());
        assertThat(status(as(get("/api/v1/me"), operator))).isEqualTo(200);
        assertThat(jdbc.sql("SELECT count(*) FROM user_session WHERE app_user_id = ? AND is_test AND absolute_expires_at <= now() + interval '2 hours 1 minute'")
                .param(operator.id()).query(Integer.class).single()).isEqualTo(1);
        assertThat(Files.exists(dir.resolve("admin.json")) && Files.exists(dir.resolve("user.json"))).isTrue();
    }

    @Test
    @DisplayName("FE-95: preferencias por defecto, guardado con versión, 409 por versión vieja y 400 por valor inválido")
    void preferences() throws Exception {
        Person user = person("user", false);
        var first = mapper.readTree(mvc.perform(as(get("/api/v1/me/preferences"), user)).andReturn().getResponse().getContentAsString());
        assertThat(first.path("version").asInt()).isZero();
        String values = mapper.writeValueAsString(first.path("values"));
        String save = "{\"expected_version\":0,\"values\":" + values + "}";
        assertThat(status(as(put("/api/v1/me/preferences").content(save), user))).isEqualTo(200);
        assertThat(status(as(put("/api/v1/me/preferences").content(save), user))).isEqualTo(409);
        assertThat(status(as(put("/api/v1/me/preferences").content("{\"expected_version\":1,\"values\":{\"mode\":\"neon\"}}"), user))).isEqualTo(400);
        String added = values.replaceFirst("\"backdrop\":\"[a-z]+\"", "\"backdrop\":\"nodes\"")
                .replaceFirst("\"font_body\":\"[a-z-]+\"", "\"font_body\":\"sora\"");
        assertThat(added).contains("\"backdrop\":\"nodes\"", "\"font_body\":\"sora\"");
        assertThat(status(as(put("/api/v1/me/preferences").content("{\"expected_version\":1,\"values\":" + added + "}"), user))).isEqualTo(200);
    }
}
