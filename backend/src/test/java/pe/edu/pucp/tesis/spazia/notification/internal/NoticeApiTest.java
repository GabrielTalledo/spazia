package pe.edu.pucp.tesis.spazia.notification.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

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

/** Avisos del espacio: el personal del alcance los crea, publica y archiva; la persona usuaria solo ve los publicados. */
@SpringBootTest
@AutoConfigureMockMvc
class NoticeApiTest {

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

    private JsonNode body(MockHttpServletResponse r) throws Exception {
        return JSON.readTree(r.getContentAsString());
    }

    @Test
    @DisplayName("Avisos: crear, publicar, archivar y filtrar por rol y alcance, con auditoría")
    void noticeLifecycle() throws Exception {
        NotificationFixture fx = new NotificationFixture(jdbc);
        UUID space = fx.space();
        UUID otherSpace = fx.space();
        UUID operator = fx.person("operator", space);
        UUID user = fx.person("user");
        String draft = "{\"kind\":\"info\",\"title\":\"Mantenimiento\",\"body\":\"Se riega el césped.\",\"status\":\"draft\"}";

        MockHttpServletResponse created = mvc.perform(write(post("/api/v1/spaces/{s}/notices", space)).content(draft)
                .with(as(operator, "operator"))).andReturn().getResponse();
        assertThat(created.getStatus()).isEqualTo(201);
        String id = body(created).path("notice_id").asString();
        assertThat(body(created).path("published_at").isNull()).isTrue();

        assertThat(mvc.perform(write(post("/api/v1/spaces/{s}/notices", space)).content(draft).with(as(user, "user"))).andReturn()
                .getResponse().getStatus()).isEqualTo(403);
        assertThat(mvc.perform(write(post("/api/v1/spaces/{s}/notices", otherSpace)).content(draft).with(as(operator, "operator")))
                .andReturn().getResponse().getStatus()).isIn(403, 404);
        assertThat(mvc.perform(write(post("/api/v1/spaces/{s}/notices", space)).content("{\"kind\":\"x\"}")
                .with(as(operator, "operator"))).andReturn().getResponse().getStatus()).isEqualTo(400);

        assertThat(body(mvc.perform(get("/api/v1/spaces/{s}/notices", space).with(as(user, "user"))).andReturn().getResponse())).isEmpty();

        MockHttpServletResponse published = mvc.perform(write(patch("/api/v1/spaces/{s}/notices/{n}", space, id))
                .content("{\"status\":\"published\"}").with(as(operator, "operator"))).andReturn().getResponse();
        assertThat(published.getStatus()).isEqualTo(200);
        assertThat(body(published).path("published_at").isString()).isTrue();
        assertThat(body(mvc.perform(get("/api/v1/spaces/{s}/notices", space).with(as(user, "user"))).andReturn().getResponse()))
                .hasSize(1);

        mvc.perform(write(patch("/api/v1/spaces/{s}/notices/{n}", space, id)).content("{\"status\":\"archived\"}")
                .with(as(operator, "operator"))).andReturn();
        assertThat(body(mvc.perform(get("/api/v1/spaces/{s}/notices", space).with(as(user, "user"))).andReturn().getResponse())).isEmpty();
        assertThat(jdbc.sql("SELECT count(*) FROM audit_log WHERE entity_type = 'notice' AND entity_id = ?").param(UUID.fromString(id))
                .query(Long.class).single()).isEqualTo(3);
    }
}
