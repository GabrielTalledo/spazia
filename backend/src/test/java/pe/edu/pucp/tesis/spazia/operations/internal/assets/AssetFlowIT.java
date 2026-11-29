package pe.edu.pucp.tesis.spazia.operations.internal.assets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import jakarta.servlet.http.Cookie;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder;
import pe.edu.pucp.tesis.spazia.audit.SessionFixture;
import pe.edu.pucp.tesis.spazia.telemetry.IngestFixture;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Pruebas clave de los activos (SPEC-030 R1 a R4, FE-88): ámbito del enlace con la tarea y ficha con su historial. */
@SpringBootTest(properties = "spazia.scheduling.poll-enabled=false")
@AutoConfigureMockMvc
class AssetFlowIT {

    @Autowired
    MockMvc mvc;
    @Autowired
    JdbcClient jdbc;
    @Autowired
    JsonMapper json;

    @Test
    @DisplayName("INV-05: un activo de otro espacio o retirado no se enlaza (422) y la tarea queda igual; la ficha lista sus tareas")
    void assetLinkStaysInsideTheSpace() throws Exception {
        UUID space = new IngestFixture(jdbc).space(1);
        UUID other = new IngestFixture(jdbc).space(1);
        SessionFixture.Person operator = SessionFixture.create(jdbc, "operator", space, other);
        String assets = "/api/v1/spaces/" + space + "/assets";
        String bench = read(send(post(assets), operator, "{\"name\":\"Banca norte\",\"kind\":\"furniture\"}")).get("asset_id").asString();
        String foreign = read(send(post("/api/v1/spaces/" + other + "/assets"), operator,
                "{\"name\":\"Poste sur\",\"kind\":\"lighting\"}")).get("asset_id").asString();
        assertThat(status(send(post(assets), operator, "{\"name\":\"Banca norte\",\"kind\":\"furniture\"}"))).isEqualTo(409);
        assertThat(status(send(post(assets), SessionFixture.create(jdbc, "operator", other), "{\"name\":\"X\",\"kind\":\"water\"}")))
                .isEqualTo(403);

        String items = "/api/v1/spaces/" + space + "/work-items";
        String task = read(send(post(items), operator, "{\"title\":\"Pintar banca\",\"status\":\"todo\",\"priority\":\"low\",\"asset_id\":\""
                + bench + "\"}")).get("work_item_id").asString();
        MvcResult crossed = send(patch(items + "/" + task), operator, "{\"asset_id\":\"" + foreign + "\"}");
        assertThat(status(crossed)).isEqualTo(422);
        assertThat(read(crossed).get("code").asString()).isEqualTo("asset_invalid");
        assertThat(read(send(get(items + "/" + task), operator, null)).get("asset_id").asString()).isEqualTo(bench);

        assertThat(status(send(patch(assets + "/" + bench), operator, "{\"status\":\"retired\"}"))).isEqualTo(200);
        assertThat(status(send(post(items), operator, "{\"title\":\"Otra\",\"status\":\"todo\",\"priority\":\"low\",\"asset_id\":\""
                + bench + "\"}"))).isEqualTo(422);

        JsonNode detail = read(send(get(assets + "/" + bench), operator, null));
        assertThat(detail.get("status").asString()).isEqualTo("retired");
        assertThat(detail.get("work_items")).hasSize(1);
        assertThat(detail.get("work_items").get(0).get("work_item_id").asString()).isEqualTo(task);
        assertThat(status(send(get("/api/v1/spaces/" + other + "/assets/" + bench), operator, null))).isEqualTo(404);
        assertThat(jdbc.sql("SELECT count(*) FROM audit_log WHERE action LIKE 'operations.asset.%' AND entity_id::text = ?")
                .param(bench).query(Integer.class).single()).isEqualTo(2);
    }

    private MvcResult send(AbstractMockHttpServletRequestBuilder<?> request, SessionFixture.Person who, String body) throws Exception {
        request.cookie(new Cookie("__Host-session", who.token())).header("Origin", "http://localhost:5173")
                .header("X-CSRF-Token", "t");
        if (body != null) {
            request.contentType(MediaType.APPLICATION_JSON).content(body);
        }
        return mvc.perform(request).andReturn();
    }

    private static int status(MvcResult result) {
        return result.getResponse().getStatus();
    }

    private JsonNode read(MvcResult result) throws Exception {
        return json.readTree(result.getResponse().getContentAsString());
    }
}
