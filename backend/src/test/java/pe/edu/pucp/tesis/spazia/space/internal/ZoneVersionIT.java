package pe.edu.pucp.tesis.spazia.space.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import jakarta.servlet.http.Cookie;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;
import org.springframework.test.web.servlet.MockMvc;
import pe.edu.pucp.tesis.spazia.audit.SessionFixture;
import pe.edu.pucp.tesis.spazia.audit.SessionFixture.Person;
import pe.edu.pucp.tesis.spazia.space.ZoneSetPublished;
import pe.edu.pucp.tesis.spazia.space.ZoneTargets;
import pe.edu.pucp.tesis.spazia.telemetry.IngestFixture;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * FE-66 (ADR-0024 P1, DLT-017, DLT-037 c): cada publicación crea un conjunto nuevo con versión anterior + 1 sin tocar la geometría de
 * las filas previas; solo admin publica y un nodo de otro espacio da 404. El puerto de devices se sustituye: aquí se prueba space.
 */
@SpringBootTest
@AutoConfigureMockMvc
@RecordApplicationEvents
class ZoneVersionIT {

    @Autowired
    MockMvc mvc;
    @Autowired
    JdbcClient jdbc;
    @Autowired
    JsonMapper json;
    @Autowired
    ApplicationEvents events;
    @MockitoBean
    ZoneTargets targets;

    UUID space;
    UUID node;
    Person admin;
    Person operator;

    @BeforeEach
    void setUp() throws Exception {
        IngestFixture fx = new IngestFixture(jdbc);
        space = fx.space(1);
        node = fx.node(space);
        admin = SessionFixture.create(jdbc, "admin");
        operator = SessionFixture.create(jdbc, "operator", space);
        when(targets.check(any(), any())).thenReturn(ZoneTargets.Target.UNKNOWN);
        when(targets.check(eq(space), eq(node))).thenReturn(ZoneTargets.Target.READY);
    }

    private static String set(String name, int x, String extra) {
        return "{\"image_width_px\":320," + extra + "\"zones\":[{\"name\":\"" + name + "\",\"active\":true,"
                + "\"polygon_px\":[[0,0],[" + x + ",0],[" + x + ",100]]}]}";
    }

    private MockHttpServletResponse publish(Person who, String body) throws Exception {
        return mvc.perform(post("/api/v1/spaces/" + space + "/zones").cookie(new Cookie("__Host-session", who.token()))
                .header("Origin", "http://localhost:5173").header("X-CSRF-Token", "t").contentType(MediaType.APPLICATION_JSON)
                .content(body)).andReturn().getResponse();
    }

    @Test
    @DisplayName("admin publica versiones consecutivas, las anteriores conservan su geometría y el historial las lista; operator recibe 403")
    void versionsAreAppendOnly() throws Exception {
        assertThat(publish(operator, set("cancha", 100, "")).getStatus()).isEqualTo(403);
        var first = publish(admin, set("cancha", 100, "\"node_id\":\"" + node + "\","));
        assertThat(first.getStatus()).isEqualTo(201);
        int v1 = json.readTree(first.getContentAsString()).get("version").asInt();
        var second = publish(admin, set("cancha", 200, ""));
        assertThat(second.getStatus()).isEqualTo(201);
        assertThat(json.readTree(second.getContentAsString()).get("version").asInt()).isEqualTo(v1 + 1);
        assertThat(jdbc.sql("SELECT polygon_px::text FROM zone WHERE space_id = ? AND zone_set_version = ?").param(space).param(v1)
                .query(String.class).single()).contains("100");
        assertThat(events.stream(ZoneSetPublished.class).filter(e -> e.spaceId().equals(space)).count()).isEqualTo(2);
        JsonNode history = json.readTree(mvc.perform(get("/api/v1/spaces/" + space + "/zones/versions")
                .cookie(new Cookie("__Host-session", operator.token()))).andReturn().getResponse().getContentAsString());
        assertThat(history.get("items").size()).isEqualTo(2);
        assertThat(history.get("items").get(0).get("zones").get(0).get("created_by_name").asString()).isEqualTo("Persona de prueba");
        assertThat(history.get("items").get(0).get("version").asInt()).isEqualTo(v1 + 1);
    }

    @Test
    @DisplayName("un nodo de otro espacio da 404 y una coordenada fuera de la imagen da 422, sin crear filas")
    void foreignNodeAndOutsideImage() throws Exception {
        assertThat(publish(admin, set("cancha", 100, "\"node_id\":\"" + UUID.randomUUID() + "\",")).getStatus()).isEqualTo(404);
        assertThat(publish(admin, set("cancha", 400, "")).getStatus()).isEqualTo(422);
        assertThat(jdbc.sql("SELECT count(*) FROM zone WHERE space_id = ?").param(space).query(Integer.class).single()).isZero();
    }
}
