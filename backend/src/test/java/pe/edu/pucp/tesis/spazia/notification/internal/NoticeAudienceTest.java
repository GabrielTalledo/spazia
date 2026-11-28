package pe.edu.pucp.tesis.spazia.notification.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.time.Instant;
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
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import pe.edu.pucp.tesis.spazia.shared.Actor;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Audiencia, consentimiento, vigencia y métricas de un aviso publicado (SPEC-021 R3 a R7). */
@SpringBootTest
@AutoConfigureMockMvc
class NoticeAudienceTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcClient jdbc;

    private static RequestPostProcessor as(UUID user, String role) {
        return authentication(new UsernamePasswordAuthenticationToken(new Actor(user, role), null,
                List.of(new SimpleGrantedAuthority("ROLE_" + role))));
    }

    private static MockHttpServletRequestBuilder write(MockHttpServletRequestBuilder b) {
        return b.header("Origin", "http://localhost:5173").header("X-CSRF-Token", "t").contentType(MediaType.APPLICATION_JSON);
    }

    private static JsonNode body(MockHttpServletResponse r) throws Exception {
        return JSON.readTree(r.getContentAsString());
    }

    @Test
    @DisplayName("Aviso: materializa la audiencia, respeta el consentimiento, no admite reenvío y expone métricas")
    void publishToAudience() throws Exception {
        NotificationFixture fx = new NotificationFixture(jdbc);
        UUID space = fx.space();
        UUID consenting = fx.person("operator", space);
        UUID silent = fx.person("operator", space);
        UUID outsider = fx.person("user");
        fx.consent(consenting, true, Instant.now());
        String notice = "{\"kind\":\"info\",\"title\":\"Riego\",\"body\":\"Se riega.\",\"status\":\"published\",\"send_email\":true";

        assertThat(mvc.perform(write(post("/api/v1/spaces/{s}/notices", space)).content(notice + "}")
                .with(as(consenting, "operator"))).andReturn().getResponse().getStatus()).isEqualTo(400);
        MockHttpServletResponse created = mvc.perform(write(post("/api/v1/spaces/{s}/notices", space))
                .content(notice + ",\"audience\":{\"kind\":\"space_users\"}}").with(as(consenting, "operator"))).andReturn()
                .getResponse();
        assertThat(created.getStatus()).isEqualTo(201);
        JsonNode view = body(created);
        UUID id = UUID.fromString(view.path("notice_id").asString());
        assertThat(view.path("delivery").path("recipients").asInt()).isEqualTo(2);
        assertThat(view.path("delivery").path("email_pending").asInt()).isEqualTo(1);
        assertThat(view.path("delivery").path("email_bounced").isNull()).isTrue();
        assertThat(fx.count(id, silent, "email")).isZero();
        assertThat(fx.count(id, outsider, "platform")).isZero();

        assertThat(mvc.perform(write(patch("/api/v1/spaces/{s}/notices/{n}", space, id)).content("{\"send_email\":false}")
                .with(as(consenting, "operator"))).andReturn().getResponse().getStatus()).isEqualTo(409);
        assertThat(mine(silent)).contains(id.toString());
        assertThat(mine(outsider)).doesNotContain(id.toString());

        jdbc.sql("UPDATE notice SET expires_at = now() - interval '1 minute' WHERE notice_id = ?").param(id).update();
        assertThat(mine(silent)).doesNotContain(id.toString());
    }

    private String mine(UUID person) throws Exception {
        String role = jdbc.sql("SELECT role FROM app_user WHERE app_user_id = ?").param(person).query(String.class).single();
        return mvc.perform(get("/api/v1/me/notices").with(as(person, role))).andReturn().getResponse().getContentAsString();
    }
}
