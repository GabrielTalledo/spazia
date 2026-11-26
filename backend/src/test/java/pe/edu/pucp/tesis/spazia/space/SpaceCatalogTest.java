package pe.edu.pucp.tesis.spazia.space;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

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
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** LOTE-F2-04 (FE-80, FE-104, FE-50, FE-98): alta de espacios, polígono con versión y capas del mapa con sus rangos. */
@SpringBootTest
@AutoConfigureMockMvc
class SpaceCatalogTest {

    private static final String SQUARE = "{\"type\":\"Polygon\",\"coordinates\":[[[-77.0,-12.0],[-76.999,-12.0],[-76.999,-11.999],"
            + "[-77.0,-11.999],[-77.0,-12.0]]]}";
    private static final String BOW_TIE = "{\"type\":\"Polygon\",\"coordinates\":[[[0,0],[1,1],[1,0],[0,1],[0,0]]]}";

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    SpaceGeometry geometry;

    private final JsonMapper json = JsonMapper.builder().build();

    private MockHttpServletResponse send(MockHttpServletRequestBuilder req, String role, String body) throws Exception {
        MockHttpServletRequestBuilder r = req.with(user("persona").roles(role)).header("Origin", "http://localhost:5173")
                .header("X-CSRF-Token", "t");
        if (body != null) {
            r = r.contentType(MediaType.APPLICATION_JSON).content(body);
        }
        return mvc.perform(r).andReturn().getResponse();
    }

    private UUID createSpace(String name, String status) throws Exception {
        MockHttpServletResponse res = send(post("/api/v1/spaces"), "admin",
                "{\"name\":\"%s\",\"kind\":\"slab\",\"capacity\":40,\"timezone\":\"America/Lima\",\"status\":\"%s\"}"
                        .formatted(name, status));
        assertThat(res.getStatus()).isEqualTo(201);
        return UUID.fromString(json.readTree(res.getContentAsString()).get("space_id").asString());
    }

    @Test
    @DisplayName("FE-80 y DLT-007: el administrador crea un espacio en borrador con capacidad; sin capacidad es 400 y el operador no crea")
    void createSpaceRequiresCapacityAndAdmin() throws Exception {
        String name = "Losa " + UUID.randomUUID();
        UUID id = createSpace(name, "draft");
        JsonNode space = json.readTree(send(get("/api/v1/spaces/{s}", id), "admin", null).getContentAsString());
        assertThat(space.get("status").asString()).isEqualTo("draft");
        assertThat(space.get("capacity").asInt()).isEqualTo(40);
        assertThat(space.get("color").asString()).matches("#[0-9a-f]{6}");
        assertThat(jdbc.sql("SELECT count(*) FROM space_variable WHERE space_id = ? AND enabled").param(id).query(Long.class).single())
                .isEqualTo(4L);

        MockHttpServletResponse noCapacity = send(post("/api/v1/spaces"), "admin",
                "{\"name\":\"Otra\",\"kind\":\"slab\",\"timezone\":\"America/Lima\"}");
        assertThat(noCapacity.getStatus()).isEqualTo(400);
        assertThat(send(post("/api/v1/spaces"), "operator", "{\"name\":\"X\"}").getStatus()).isEqualTo(403);
        assertThat(send(post("/api/v1/spaces"), "admin",
                "{\"name\":\"%s\",\"kind\":\"slab\",\"capacity\":5,\"timezone\":\"America/Lima\"}".formatted(name)).getStatus())
                .isEqualTo(409);
        // Un usuario no ve el borrador: 404 y fuera de la lista (INV-05).
        assertThat(send(get("/api/v1/spaces/{s}", id), "user", null).getStatus()).isEqualTo(404);
        assertThat(send(get("/api/v1/spaces"), "user", null).getContentAsString()).doesNotContain(id.toString());
    }

    @Test
    @DisplayName("DLT-035: el polígono con autointersección es 422; uno válido sube la versión y una versión vencida es 409")
    void boundaryVersioningAndSelfIntersection() throws Exception {
        UUID id = createSpace("Parque " + UUID.randomUUID(), "active");
        String bad = "{\"boundary_geojson\":%s,\"expected_version\":0}".formatted(BOW_TIE);
        assertThat(send(put("/api/v1/spaces/{s}/boundary", id), "admin", bad).getStatus()).isEqualTo(422);
        // El operador sin asignación a este espacio no lo edita (INV-05).
        assertThat(send(put("/api/v1/spaces/{s}/boundary", id), "operator", bad).getStatus()).isEqualTo(403);

        String ok = "{\"boundary_geojson\":%s,\"expected_version\":0}".formatted(SQUARE);
        MockHttpServletResponse saved = send(put("/api/v1/spaces/{s}/boundary", id), "admin", ok);
        assertThat(saved.getStatus()).isEqualTo(200);
        assertThat(json.readTree(saved.getContentAsString()).get("boundary_version").asInt()).isEqualTo(1);
        assertThat(send(put("/api/v1/spaces/{s}/boundary", id), "admin", ok).getStatus()).isEqualTo(409);
        assertThat(jdbc.sql("SELECT count(*) FROM audit_log WHERE entity_id = ? AND action = 'space.boundary'").param(id)
                .query(Long.class).single()).isEqualTo(1L);

        assertThat(geometry.distanceToBoundaryMeters(id, -11.9995, -76.9995)).contains(0.0);
        assertThat(geometry.isInsideOrNear(id, -11.9995, -76.9995)).isTrue();
        assertThat(geometry.isInsideOrNear(id, -11.9, -76.9)).isFalse();
    }

    @Test
    @DisplayName("SD-02: las capas parten de los rangos de referencia; tramos solapados son 422, versión vencida 409 y restablecer vuelve a default")
    void mapLayerBands() throws Exception {
        UUID id = createSpace("Cancha " + UUID.randomUUID(), "active");
        JsonNode layers = json.readTree(send(get("/api/v1/spaces/{s}/map-layers", id), "admin", null).getContentAsString());
        assertThat(layers.get("layers")).hasSize(4);
        JsonNode uv = layers.get("layers").get(3);
        assertThat(uv.get("layer").asString()).isEqualTo("uv");
        assertThat(uv.get("source").asString()).isEqualTo("default");
        assertThat(uv.get("bands")).hasSize(5);

        String overlap = "{\"expected_version\":0,\"bands\":[{\"to\":4,\"level\":\"low\"},{\"from\":3,\"level\":\"high\"}]}";
        assertThat(send(put("/api/v1/spaces/{s}/map-layers/uv", id), "admin", overlap).getStatus()).isEqualTo(422);
        String valid = "{\"expected_version\":0,\"bands\":[{\"to\":4,\"level\":\"low\"},{\"from\":4,\"level\":\"high\"}]}";
        MockHttpServletResponse saved = send(put("/api/v1/spaces/{s}/map-layers/uv", id), "admin", valid);
        assertThat(saved.getStatus()).isEqualTo(200);
        assertThat(json.readTree(saved.getContentAsString()).get("source").asString()).isEqualTo("custom");
        assertThat(send(put("/api/v1/spaces/{s}/map-layers/uv", id), "admin", valid).getStatus()).isEqualTo(409);

        assertThat(send(delete("/api/v1/spaces/{s}/map-layers/uv", id), "admin", null).getStatus()).isEqualTo(204);
        JsonNode after = json.readTree(send(get("/api/v1/spaces/{s}/map-layers", id), "user", null).getContentAsString());
        assertThat(after.get("layers").get(3).get("source").asString()).isEqualTo("default");
    }
}
