package pe.edu.pucp.tesis.spazia.notification.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.time.Instant;
import java.time.LocalDate;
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

/** Plantilla de un borrador, omitidos por preferencia y campos reservados al personal (SPEC-021 R6 y R7, INV-05). */
@SpringBootTest
@AutoConfigureMockMvc
class NoticeDraftAndViewTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcClient jdbc;

    @Test
    @DisplayName("Borrador: el cambio guarda plantilla y variables, las valida y permite quitarlas")
    void draftKeepsTemplate() throws Exception {
        NotificationFixture fx = new NotificationFixture(jdbc);
        UUID space = fx.space();
        UUID operator = fx.person("operator", space);
        UUID template = template(space, operator);
        JsonNode draft = body(create(space, operator, "{\"kind\":\"info\",\"title\":\"Riego\",\"body\":\"Texto\",\"status\":\"draft\"}"));
        String id = draft.path("notice_id").asString();

        MockHttpServletResponse changed = change(space, operator, id,
                "{\"template_id\":\"" + template + "\",\"variables\":{\"reason\":\"riego\"}}");
        assertThat(changed.getStatus()).isEqualTo(200);
        JsonNode saved = only(space, operator, "operator");
        assertThat(saved.path("template_id").asString()).isEqualTo(template.toString());
        assertThat(saved.path("variables").path("reason").asString()).isEqualTo("riego");
        assertThat(saved.path("body").asString()).isEqualTo("Cerrado por riego.");

        change(space, operator, id, "{\"variables\":{\"reason\":\"pintado\"}}");
        assertThat(only(space, operator, "operator").path("body").asString()).isEqualTo("Cerrado por pintado.");

        assertThat(code(change(space, operator, id, "{\"template_id\":\"" + UUID.randomUUID() + "\"}"))).isEqualTo("400 unknown_template");
        assertThat(code(change(space, operator, id, "{\"variables\":{}}"))).isEqualTo("400 missing_variable");

        change(space, operator, id, "{\"template_id\":null,\"title\":\"Libre\",\"body\":\"Sin plantilla.\"}");
        JsonNode cleared = only(space, operator, "operator");
        assertThat(cleared.path("template_id").isNull()).isTrue();
        assertThat(cleared.path("variables").isNull()).isTrue();
        assertThat(cleared.path("body").asString()).isEqualTo("Sin plantilla.");
    }

    @Test
    @DisplayName("Aviso publicado: cuenta a quien se omitió por preferencia y reserva audiencia, plantilla y métricas al personal")
    void staffOnlyFields() throws Exception {
        NotificationFixture fx = new NotificationFixture(jdbc);
        UUID space = fx.space();
        UUID operator = fx.person("operator", space);
        fx.person("operator", space);
        UUID reader = fx.person("user");
        jdbc.sql("INSERT INTO favorite_space (app_user_id, space_id, position) VALUES (?, ?, 1)").param(reader).param(space).update();
        fx.consent(operator, true, Instant.now());
        UUID template = template(space, operator);

        MockHttpServletResponse created = create(space, operator, "{\"kind\":\"info\",\"title\":\"x\",\"body\":\"x\","
                + "\"status\":\"published\",\"send_email\":true,\"audience\":{\"kind\":\"space_users\"},\"template_id\":\"" + template
                + "\",\"variables\":{\"reason\":\"riego\"}}");
        assertThat(created.getStatus()).isEqualTo(201);
        create(space, operator, "{\"kind\":\"info\",\"title\":\"Tablero\",\"body\":\"Sin correo.\",\"status\":\"published\"}");

        JsonNode staff = byTemplate(list(space, operator, "operator"), true);
        assertThat(staff.path("delivery").path("recipients").asInt()).isEqualTo(3);
        assertThat(staff.path("delivery").path("email_pending").asInt()).isEqualTo(1);
        assertThat(staff.path("delivery").path("email_skipped").asInt()).isEqualTo(2);
        JsonNode board = byTemplate(list(space, operator, "operator"), false);
        assertThat(board.path("delivery").path("recipients").asInt()).isZero();
        assertThat(board.path("delivery").path("email_skipped").asInt()).isZero();

        for (JsonNode seen : list(space, reader, "user")) {
            for (String field : List.of("audience", "template_id", "variables", "delivery")) {
                assertThat(seen.path(field).isNull()).as(field).isTrue();
            }
        }
        assertThat(list(space, reader, "user").size()).isEqualTo(2);
    }

    @Test
    @DisplayName("Vista previa: excede el presupuesto solo si los correos superan lo disponible, límite menos usados")
    void previewAgainstAvailableBudget() throws Exception {
        NotificationFixture fx = new NotificationFixture(jdbc);
        UUID space = fx.space();
        UUID operator = fx.person("operator", space);
        fx.consent(operator, true, Instant.now());
        LocalDate today = LocalDate.now(NotificationFixture.LIMA);
        List<int[]> before = jdbc.sql("SELECT daily_limit, used FROM notification_email_budget WHERE day = ?").param(today)
                .query((rs, i) -> new int[] {rs.getInt(1), rs.getInt(2)}).list();
        try {
            for (int[] expected : new int[][] {{1, 0}, {79, 0}, {80, 1}}) {
                jdbc.sql("INSERT INTO notification_email_budget (day, daily_limit, used) VALUES (?, 80, ?) "
                        + "ON CONFLICT (day) DO UPDATE SET daily_limit = 80, used = excluded.used").param(today).param(expected[0]).update();
                JsonNode preview = body(send(post("/api/v1/spaces/{s}/notice-audience-preview", space), operator,
                        "{\"kind\":\"space_users\"}"));
                assertThat(preview.path("email_count").asInt()).isEqualTo(1);
                assertThat(preview.path("over_budget").asBoolean()).as("usados %d", expected[0]).isEqualTo(expected[1] == 1);
            }
        } finally {
            jdbc.sql("DELETE FROM notification_email_budget WHERE day = ?").param(today).update();
            before.forEach(r -> jdbc.sql("INSERT INTO notification_email_budget (day, daily_limit, used) VALUES (?, ?, ?)")
                    .param(today).param(r[0]).param(r[1]).update());
        }
    }

    private static JsonNode byTemplate(JsonNode list, boolean templated) {
        for (JsonNode n : list) {
            if (n.path("template_id").isNull() != templated) {
                return n;
            }
        }
        throw new AssertionError("Falta el aviso en la lista");
    }

    private UUID template(UUID space, UUID author) {
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO message_template (message_template_id, space_id, name, kind, title_template, body_template, variables, created_by)
                VALUES (?, ?, 'Cierre', 'info', 'Cierre', 'Cerrado por {{reason}}.', ARRAY['reason'], ?)
                """).param(id).param(space).param(author).update();
        return id;
    }

    private MockHttpServletResponse create(UUID space, UUID operator, String content) throws Exception {
        return send(post("/api/v1/spaces/{s}/notices", space), operator, content);
    }

    private MockHttpServletResponse change(UUID space, UUID operator, String notice, String content) throws Exception {
        return send(patch("/api/v1/spaces/{s}/notices/{n}", space, notice), operator, content);
    }

    private MockHttpServletResponse send(MockHttpServletRequestBuilder request, UUID operator, String content) throws Exception {
        return mvc.perform(request.header("Origin", "http://localhost:5173").header("X-CSRF-Token", "t")
                .contentType(MediaType.APPLICATION_JSON).content(content).with(as(operator, "operator"))).andReturn().getResponse();
    }

    private JsonNode list(UUID space, UUID person, String role) throws Exception {
        return body(mvc.perform(get("/api/v1/spaces/{s}/notices", space).with(as(person, role))).andReturn().getResponse());
    }

    private JsonNode only(UUID space, UUID person, String role) throws Exception {
        return list(space, person, role).get(0);
    }

    private static RequestPostProcessor as(UUID user, String role) {
        return authentication(new UsernamePasswordAuthenticationToken(new Actor(user, role), null,
                List.of(new SimpleGrantedAuthority("ROLE_" + role))));
    }

    private static JsonNode body(MockHttpServletResponse r) throws Exception {
        return JSON.readTree(r.getContentAsString());
    }

    private static String code(MockHttpServletResponse r) throws Exception {
        return r.getStatus() + " " + body(r).path("code").asString();
    }
}
