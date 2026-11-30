package pe.edu.pucp.tesis.spazia.space.internal.templates;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import jakarta.servlet.http.Cookie;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import pe.edu.pucp.tesis.spazia.audit.SessionFixture;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Plantillas de espacio (SPEC-030 R5 a R8, FE-81): la plantilla se copia al crear el espacio y después cada uno cambia sin tocar al
 * otro; un perfil con una variable fuera del catálogo responde 422 y uno con reservable=false deja el espacio sin reservas.
 */
@SpringBootTest
@AutoConfigureMockMvc
class SpaceTemplateFlowTest {

    private static final String HOURS = "{\"mon\":[[\"07:00\",\"21:00\"]],\"tue\":[],\"wed\":[],\"thu\":[],\"fri\":[],\"sat\":[],\"sun\":[]}";

    @Autowired
    MockMvc mvc;
    @Autowired
    JdbcClient jdbc;

    private final JsonMapper json = JsonMapper.builder().build();
    private final Map<String, SessionFixture.Person> people = new HashMap<>();

    @Test
    @DisplayName("R6 y R7: el espacio copia variables, reglas y política; editar uno no cambia al otro y la plantilla sube de versión")
    void templateIsCopiedAndBothEvolveApart() throws Exception {
        String profile = profile("[\"temperature\",\"occupancy\"]");
        MockHttpServletResponse bad = send(post("/api/v1/space-templates"), "admin",
                "{\"name\":\"Mala %s\",\"template_kind\":\"park\",\"profile\":%s}".formatted(UUID.randomUUID(),
                        profile("[\"temperature\",\"no_existe\"]")));
        assertThat(bad.getStatus()).isEqualTo(422);
        assertThat(bad.getContentAsString()).contains("profile.variables");
        assertThat(send(post("/api/v1/space-templates"), "operator", "{}").getStatus()).isEqualTo(403);

        JsonNode template = read(send(post("/api/v1/space-templates"), "admin",
                "{\"name\":\"Plaza %s\",\"template_kind\":\"park\",\"profile\":%s}".formatted(UUID.randomUUID(), profile)), 201);
        String templateId = template.get("template_id").asString();
        assertThat(template.get("version").asInt()).isEqualTo(1);

        JsonNode space = read(send(post("/api/v1/spaces"), "admin",
                "{\"name\":\"Plaza %s\",\"kind\":\"park\",\"capacity\":80,\"timezone\":\"America/Lima\",\"template_id\":\"%s\"}"
                        .formatted(UUID.randomUUID(), templateId)), 201);
        UUID spaceId = UUID.fromString(space.get("space_id").asString());
        assertThat(enabledVariables(spaceId)).containsExactly("occupancy", "temperature");
        assertThat(count("SELECT count(*) FROM alert_rule WHERE space_id = ?", spaceId)).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM booking_policy WHERE space_id = ? AND slot_minutes = 30", spaceId)).isEqualTo(1);
        assertThat(jdbc.sql("SELECT template_version FROM space WHERE space_id = ?").param(spaceId).query(Integer.class).single())
                .isEqualTo(1);

        JsonNode edited = read(send(patch("/api/v1/space-templates/" + templateId), "admin",
                "{\"profile\":%s}".formatted(profile("[\"temperature\",\"uv_index\",\"occupancy\"]"))), 200);
        assertThat(edited.get("version").asInt()).isEqualTo(2);
        assertThat(enabledVariables(spaceId)).containsExactly("occupancy", "temperature");
        assertThat(jdbc.sql("SELECT template_version FROM space WHERE space_id = ?").param(spaceId).query(Integer.class).single())
                .isEqualTo(1);

        assertThat(send(patch("/api/v1/spaces/" + spaceId), "admin", "{\"capacity\":95}").getStatus()).isEqualTo(200);
        JsonNode after = read(send(get("/api/v1/space-templates/" + templateId), "admin", null), 200);
        assertThat(after.get("version").asInt()).isEqualTo(2);
        assertThat(after.get("profile").get("capacity").asInt()).isEqualTo(60);
        assertThat(count("SELECT count(*) FROM audit_log WHERE action LIKE 'space.template_%' AND entity_id::text = ?", templateId))
                .isEqualTo(2);
    }

    @Test
    @DisplayName("R5: con un perfil que no admite reservas el espacio no recibe política y rechaza reservas con 409")
    void notReservableProfileLeavesSpaceWithoutBookings() throws Exception {
        String profile = profile("[\"temperature\"]").replace("\"reservable\":true", "\"reservable\":false");
        JsonNode template = read(send(post("/api/v1/space-templates"), "admin",
                "{\"name\":\"Explanada %s\",\"template_kind\":\"esplanade\",\"profile\":%s}".formatted(UUID.randomUUID(), profile)), 201);
        JsonNode space = read(send(post("/api/v1/spaces"), "admin",
                "{\"name\":\"Explanada %s\",\"kind\":\"other\",\"capacity\":200,\"timezone\":\"America/Lima\",\"status\":\"active\","
                        .formatted(UUID.randomUUID()) + "\"template_id\":\"%s\"}".formatted(template.get("template_id").asString())), 201);
        UUID spaceId = UUID.fromString(space.get("space_id").asString());
        assertThat(count("SELECT count(*) FROM booking_policy WHERE space_id = ?", spaceId)).isZero();

        Instant start = Instant.now().plus(Duration.ofDays(1)).truncatedTo(ChronoUnit.HOURS);
        MockHttpServletResponse booked = send(post("/api/v1/spaces/" + spaceId + "/reservations"), "admin",
                "{\"starts_at\":\"%s\",\"ends_at\":\"%s\",\"party_size\":2}".formatted(start, start.plus(Duration.ofHours(1))));
        assertThat(booked.getStatus()).isEqualTo(409);
        assertThat(booked.getContentAsString()).contains("space_not_reservable");
    }

    @Test
    @DisplayName("R5: la lista de plantillas responde con y sin filtro de estado")
    void templatesAreListedWithAndWithoutStatus() throws Exception {
        String templateId = read(send(post("/api/v1/space-templates"), "admin",
                "{\"name\":\"Cancha %s\",\"template_kind\":\"park\",\"profile\":%s}"
                        .formatted(UUID.randomUUID(), profile("[\"temperature\"]"))), 201).get("template_id").asString();

        assertThat(read(send(get("/api/v1/space-templates"), "admin", null), 200).toString()).contains(templateId);
        assertThat(read(send(get("/api/v1/space-templates?status=active"), "admin", null), 200).toString()).contains(templateId);
    }

    private static String profile(String variables) {
        return """
                {"space_kind":"park","capacity":60,"timezone":"America/Lima","opening_hours":%s,"reservable":true,
                 "variables":%s,
                 "alert_rules":[{"variable":"temperature","operator":"gt","threshold":31,"duration_minutes":20,"severity":"medium"}],
                 "booking_policy":{"slot_minutes":30,"min_minutes":30,"max_minutes":120,"max_advance_days":7,"max_active_per_user":2,
                   "cancel_deadline_minutes":60,"no_show_release_minutes":15,"waitlist_enabled":false}}"""
                .formatted(HOURS, variables);
    }

    private List<String> enabledVariables(UUID space) {
        return jdbc.sql("""
                        SELECT c.code FROM space_variable v JOIN variable_catalog c ON c.variable_id = v.variable_id
                        WHERE v.space_id = ? AND v.enabled ORDER BY c.code""").param(space).query(String.class).list();
    }

    private int count(String sql, Object value) {
        return jdbc.sql(sql).param(value).query(Integer.class).single();
    }

    private JsonNode read(MockHttpServletResponse res, int expected) throws Exception {
        assertThat(res.getStatus()).as(res.getContentAsString()).isEqualTo(expected);
        return json.readTree(res.getContentAsString());
    }

    private MockHttpServletResponse send(MockHttpServletRequestBuilder req, String role, String body) throws Exception {
        SessionFixture.Person who = people.get(role);
        if (who == null) {
            who = SessionFixture.create(jdbc, role);
            people.put(role, who);
        }
        MockHttpServletRequestBuilder r = req.cookie(new Cookie("__Host-session", who.token()))
                .header("Origin", "http://localhost:5173").header("X-CSRF-Token", "t");
        if (body != null) {
            r = r.contentType(MediaType.APPLICATION_JSON).content(body);
        }
        return mvc.perform(r).andReturn().getResponse();
    }
}
