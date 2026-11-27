package pe.edu.pucp.tesis.spazia.notification.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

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

/** FE-36 y FE-30: la bandeja muestra solo lo propio con enlace al origen; lectura individual y masiva; correo exige consentimiento. */
@SpringBootTest
@AutoConfigureMockMvc
class InboxApiTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String ORIGIN = "http://localhost:5173";

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcClient jdbc;

    private static RequestPostProcessor as(UUID user, String role) {
        return authentication(new UsernamePasswordAuthenticationToken(new Actor(user, role), null,
                List.of(new SimpleGrantedAuthority("ROLE_" + role))));
    }

    private static MockHttpServletRequestBuilder write(MockHttpServletRequestBuilder b) {
        return b.header("Origin", ORIGIN).header("X-CSRF-Token", "t").contentType(MediaType.APPLICATION_JSON);
    }

    /** Aviso de cierre ya registrado en la plataforma para una persona. */
    private UUID closureFor(UUID space, UUID person) {
        UUID closure = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO notification (notification_id, space_id, source_kind, source_id, recipient_id, stage, channel, state,
                                          next_attempt_at, template_code, payload, sent_at)
                VALUES (?, ?, 'closure', ?, ?, 'initial', 'platform', 'sent', now(), 'closure_notice',
                        '{"title":"Cierre programado","body":"Tu reserva quedó liberada."}', now())
                """).param(UUID.randomUUID()).param(space).param(closure).param(person).update();
        return closure;
    }

    @Test
    @DisplayName("FE-36 / FE-30: bandeja propia con origen, lectura individual y masiva; correo sin consentimiento responde 422")
    void inboxReadAndConsent() throws Exception {
        NotificationFixture fx = new NotificationFixture(jdbc);
        UUID space = fx.space();
        UUID me = fx.person("user");
        UUID other = fx.person("user");
        UUID first = closureFor(space, me);
        closureFor(space, me);
        closureFor(space, other);

        MockHttpServletResponse r = mvc.perform(get("/api/v1/me/notifications").param("limit", "1").with(as(me, "user"))).andReturn()
                .getResponse();
        assertThat(r.getStatus()).isEqualTo(200);
        JsonNode page = JSON.readTree(r.getContentAsString());
        assertThat(page.path("items")).hasSize(1);
        assertThat(page.path("next_cursor").isString()).isTrue();
        assertThat(page.path("items").get(0).path("title").asString()).isEqualTo("Cierre programado");

        UUID mine = jdbc.sql("SELECT notification_id FROM notification WHERE source_id = ? AND recipient_id = ?").param(first).param(me)
                .query(UUID.class).single();
        UUID theirs = jdbc.sql("SELECT notification_id FROM notification WHERE recipient_id = ?").param(other).query(UUID.class).single();
        assertThat(mvc.perform(write(post("/api/v1/me/notifications/{id}/read", theirs)).with(as(me, "user"))).andReturn().getResponse()
                .getStatus()).isEqualTo(404);
        assertThat(mvc.perform(write(post("/api/v1/me/notifications/{id}/read", mine)).with(as(me, "user"))).andReturn().getResponse()
                .getStatus()).isEqualTo(204);
        MockHttpServletResponse all = mvc.perform(write(post("/api/v1/me/notifications/read-all")).content("{}").with(as(me, "user")))
                .andReturn().getResponse();
        assertThat(JSON.readTree(all.getContentAsString()).path("updated").asInt()).isEqualTo(1);
        assertThat(jdbc.sql("SELECT count(*) FROM notification WHERE recipient_id = ? AND read_at IS NULL").param(other).query(Long.class)
                .single()).isEqualTo(1);

        MockHttpServletResponse noConsent = mvc.perform(write(put("/api/v1/me/notification-settings"))
                .content("{\"preferred_channel\":\"email\"}").with(as(me, "user"))).andReturn().getResponse();
        assertThat(noConsent.getStatus()).isEqualTo(422);
        MockHttpServletResponse ok = mvc.perform(write(put("/api/v1/me/notification-settings")).content(
                "{\"preferred_channel\":\"email\",\"consent\":{\"channel\":\"email\",\"granted\":true,\"notice_version\":\"2026-11\"}}")
                .with(as(me, "user"))).andReturn().getResponse();
        assertThat(ok.getStatus()).isEqualTo(200);
        JsonNode settings = JSON.readTree(ok.getContentAsString());
        assertThat(settings.path("preferred_channel").asString()).isEqualTo("email");
        assertThat(settings.path("consents").get(0).path("decided_at").isString()).isTrue();
    }
}
