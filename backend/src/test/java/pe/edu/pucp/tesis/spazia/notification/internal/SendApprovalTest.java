package pe.edu.pucp.tesis.spazia.notification.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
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
import org.springframework.test.web.servlet.MockMvc;
import pe.edu.pucp.tesis.spazia.notification.internal.approval.ApprovalService;
import pe.edu.pucp.tesis.spazia.shared.Actor;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Umbral de aprobación, vencimiento a las 72 h y audiencia del espacio con su operador (FE-34, SPEC-026 R1 a R5, DPR-085). */
@SpringBootTest(properties = "spazia.scheduling.poll-enabled=false")
@AutoConfigureMockMvc
class SendApprovalTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Autowired
    MockMvc mvc;
    @Autowired
    JdbcClient jdbc;
    @Autowired
    ApprovalService approvals;

    @Test
    @DisplayName("Aprobación: 200 destinatarios salen; con 201 nada se encola hasta que decide un administrador y a las 72 h vence")
    void largeSendsWaitForApproval() throws Exception {
        NotificationFixture fx = new NotificationFixture(jdbc);
        UUID space = fx.space();
        UUID operator = fx.person("operator", space);
        UUID admin = fx.person("admin");
        favorites(space, 199);

        JsonNode direct = publish(space, operator);
        assertThat(direct.path("status").asString()).isEqualTo("published");
        assertThat(queued(id(direct))).isEqualTo(200);
        assertThat(fx.count(id(direct), operator, "platform")).isEqualTo(1);

        favorites(space, 1);
        JsonNode held = publish(space, operator);
        assertThat(held.path("status").asString()).isEqualTo("pending_approval");
        assertThat(queued(id(held))).isZero();

        UUID approval = approvalOf(id(held));
        Instant requested = jdbc.sql("SELECT requested_at FROM send_approval WHERE approval_id = ?").param(approval)
                .query((rs, n) -> rs.getObject(1, OffsetDateTime.class).toInstant()).single();
        approvals.expire(requested.plus(Duration.ofHours(72)).minusSeconds(1));
        assertThat(status(approval)).isEqualTo("pending");
        assertThat(approve(approval, operator, "operator").getStatus()).isEqualTo(403);
        approvals.expire(requested.plus(Duration.ofHours(72)));
        assertThat(status(approval)).isEqualTo("expired");
        assertThat(approve(approval, admin, "admin").getStatus()).isEqualTo(409);
        assertThat(queued(id(held))).isZero();

        UUID second = id(publish(space, operator));
        assertThat(queued(second)).isZero();
        assertThat(approve(approvalOf(second), admin, "admin").getStatus()).isEqualTo(200);
        assertThat(queued(second)).isEqualTo(201);
    }

    private void favorites(UUID space, int people) {
        jdbc.sql("""
                WITH created AS (
                    INSERT INTO app_user (app_user_id, issuer, subject, email, display_name, avatar_color, role, status)
                    SELECT p.id, 'test', p.id::text, p.id::text || '@example.test', 'Persona', '#445566', 'user', 'active'
                      FROM (SELECT gen_random_uuid() AS id FROM generate_series(1, :n)) p
                    RETURNING app_user_id)
                INSERT INTO favorite_space (app_user_id, space_id, position) SELECT app_user_id, :space, 1 FROM created
                """).param("n", people).param("space", space).update();
    }

    private JsonNode publish(UUID space, UUID operator) throws Exception {
        MockHttpServletResponse created = send("/api/v1/spaces/" + space + "/notices", operator, "operator", """
                {"kind":"info","title":"Riego","body":"Se riega.","status":"published","audience":{"kind":"space_users"}}
                """);
        assertThat(created.getStatus()).isEqualTo(201);
        return JSON.readTree(created.getContentAsString());
    }

    private MockHttpServletResponse approve(UUID approval, UUID person, String role) throws Exception {
        return send("/api/v1/send-approvals/" + approval + "/approve", person, role, "");
    }

    private MockHttpServletResponse send(String path, UUID person, String role, String body) throws Exception {
        var caller = authentication(new UsernamePasswordAuthenticationToken(new Actor(person, role), null,
                List.of(new SimpleGrantedAuthority("ROLE_" + role))));
        return mvc.perform(post(path).with(caller).header("Origin", "http://localhost:5173").header("X-CSRF-Token", "t")
                .contentType(MediaType.APPLICATION_JSON).content(body)).andReturn().getResponse();
    }

    private static UUID id(JsonNode notice) {
        return UUID.fromString(notice.path("notice_id").asString());
    }

    private long queued(UUID source) {
        return jdbc.sql("SELECT count(*) FROM notification WHERE source_id = ?").param(source).query(Long.class).single();
    }

    private UUID approvalOf(UUID subject) {
        return jdbc.sql("SELECT approval_id FROM send_approval WHERE subject_id = ?").param(subject).query(UUID.class).single();
    }

    private String status(UUID approval) {
        return jdbc.sql("SELECT status FROM send_approval WHERE approval_id = ?").param(approval).query(String.class).single();
    }
}
