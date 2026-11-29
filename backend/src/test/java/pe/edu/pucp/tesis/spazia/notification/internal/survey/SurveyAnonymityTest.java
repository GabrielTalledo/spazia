package pe.edu.pucp.tesis.spazia.notification.internal.survey;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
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
import pe.edu.pucp.tesis.spazia.shared.Actor;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Respuesta única y anónima de una encuesta (FE-38, INV-05, SPEC-026 R10 a R12). */
@SpringBootTest(properties = "spazia.scheduling.poll-enabled=false")
@AutoConfigureMockMvc
class SurveyAnonymityTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Autowired
    MockMvc mvc;
    @Autowired
    JdbcClient jdbc;

    @Test
    @DisplayName("Encuesta: la segunda respuesta se rechaza y ningún dato une la respuesta con la persona")
    void answersOnceWithoutIdentity() throws Exception {
        UUID space = space();
        UUID operator = person("operator", space);
        UUID user = person("user");
        MockHttpServletResponse created = send("/api/v1/spaces/" + space + "/surveys", operator, "operator", """
                {"title":"¿Cómo te fue?","questions":[
                  {"kind":"single_choice","prompt":"¿Volverías?","options":["Sí","No"]},
                  {"kind":"scale","prompt":"Limpieza"}]}
                """);
        assertThat(created.getStatus()).isEqualTo(201);
        JsonNode survey = JSON.readTree(created.getContentAsString());
        String base = "/api/v1/spaces/" + space + "/surveys/" + survey.path("survey_id").asString();
        assertThat(send(base + "/publish", operator, "operator", "").getStatus()).isEqualTo(200);
        JsonNode questions = survey.path("questions");
        String answer = """
                {"answers":[{"question_id":"%s","option_index":0},{"question_id":"%s","scale_value":4}]}
                """.formatted(questions.get(0).path("question_id").asString(), questions.get(1).path("question_id").asString());

        assertThat(send(base + "/responses", user, "user", answer).getStatus()).isEqualTo(204);
        assertThat(send(base + "/responses", user, "user", answer).getStatus()).isEqualTo(409);

        UUID id = UUID.fromString(survey.path("survey_id").asString());
        assertThat(jdbc.sql("SELECT count(*) FROM survey_response WHERE survey_id = ?").param(id).query(Long.class).single())
                .isEqualTo(1);
        assertThat(columns("survey_response")).containsExactlyInAnyOrder("response_id", "survey_id", "space_id", "answers");
        assertThat(columns("survey_participation")).containsExactlyInAnyOrder("survey_id", "app_user_id", "space_id");
        assertThat(foreignTables("survey_response")).containsExactly("survey");
        assertThat(jdbc.sql("SELECT answers::text FROM survey_response WHERE survey_id = ?").param(id).query(String.class).single())
                .doesNotContain(user.toString());
        assertThat(jdbc.sql("SELECT count(*) FROM audit_log WHERE actor_id = ? OR detail::text LIKE ?").param(user)
                .param("%" + user + "%").query(Long.class).single()).isZero();
    }

    private List<String> columns(String table) {
        return jdbc.sql("SELECT column_name FROM information_schema.columns WHERE table_schema = current_schema() AND table_name = ?")
                .param(table).query(String.class).list();
    }

    /** Tablas a las que apunta alguna clave foránea de la tabla dada. */
    private List<String> foreignTables(String table) {
        return jdbc.sql("SELECT DISTINCT confrelid::regclass::text FROM pg_constraint WHERE contype = 'f' AND conrelid = ?::regclass")
                .param(table).query(String.class).list();
    }

    private MockHttpServletResponse send(String path, UUID person, String role, String body) throws Exception {
        var caller = authentication(new UsernamePasswordAuthenticationToken(new Actor(person, role), null,
                List.of(new SimpleGrantedAuthority("ROLE_" + role))));
        return mvc.perform(post(path).with(caller).header("Origin", "http://localhost:5173").header("X-CSRF-Token", "t")
                .contentType(MediaType.APPLICATION_JSON).content(body)).andReturn().getResponse();
    }

    private UUID space() {
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO space (space_id, name, slug, kind, capacity, opening_hours, color, public_data_enabled, status)
                VALUES (:s, 'Parque', :slug, 'park', 40, '{}'::jsonb, '#112233', false, 'active')
                """).param("s", id).param("slug", id.toString().replace("-", "").substring(0, 10)).update();
        return id;
    }

    private UUID person(String role, UUID... spaces) {
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO app_user (app_user_id, issuer, subject, email, display_name, avatar_color, role, status)
                VALUES (:id, 'test', :id::text, :mail, 'Persona', '#445566', :role, 'active')
                """).param("id", id).param("mail", id + "@example.test").param("role", role).update();
        for (UUID s : spaces) {
            jdbc.sql("INSERT INTO space_assignment (app_user_id, space_id) VALUES (?, ?)").param(id).param(s).update();
        }
        return id;
    }
}
