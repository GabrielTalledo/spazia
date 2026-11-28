package pe.edu.pucp.tesis.spazia.operations.internal.maintenance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import jakarta.servlet.http.Cookie;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import pe.edu.pucp.tesis.spazia.audit.SessionFixture;
import pe.edu.pucp.tesis.spazia.telemetry.IngestFixture;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Las ocho operaciones del plan de mantenimiento (FE-18, SPEC-024 §2.4): roles, alcance por espacio, validación y auditoría. */
@SpringBootTest
@AutoConfigureMockMvc
class MaintenancePlanApiIT {

    private static final String GENERAL = "/api/v1/maintenance-plan";
    private static final String ITEM = """
            {"title":"Revisar luminarias","asset":"Poste 3","every_days":30,"next_due":"2027-01-15","active":true}
            """;

    @Autowired
    MockMvc mvc;
    @Autowired
    JdbcClient jdbc;
    @Autowired
    JsonMapper json;

    @Test
    void generalAndSpacePlansKeepTheirScopeAndAuditEveryChange() throws Exception {
        IngestFixture fixture = new IngestFixture(jdbc);
        UUID mine = fixture.space(1);
        UUID other = fixture.space(1);
        SessionFixture.Person admin = SessionFixture.create(jdbc, "admin");
        SessionFixture.Person operator = SessionFixture.create(jdbc, "operator", mine);
        String ofMine = "/api/v1/spaces/" + mine + "/maintenance-plan";

        send(operator, get(GENERAL), null, 403);
        send(operator, post(GENERAL), ITEM, 403);
        send(operator, get("/api/v1/spaces/" + other + "/maintenance-plan"), null, 403);
        send(operator, get("/api/v1/spaces/" + UUID.randomUUID() + "/maintenance-plan"), null, 404);

        String general = send(admin, post(GENERAL), ITEM, 201).path("plan_item_id").asString();
        String spaced = send(operator, post(ofMine), ITEM, 201).path("plan_item_id").asString();
        send(admin, post(GENERAL), ITEM.replace("{", "{\"space_id\":\"" + mine + "\","), 400);
        send(operator, post(ofMine), ITEM.replace("30", "367"), 400);
        send(operator, post(ofMine), ITEM.replace("2027-01-15", "2027-02-30"), 400);

        assertThat(send(admin, get(GENERAL), null, 200).toString()).contains(general).doesNotContain(spaced);
        assertThat(send(operator, get(ofMine), null, 200).path("items")).hasSize(1);

        // Un ítem de otro ámbito no existe para la ruta.
        send(operator, put(ofMine + "/" + general), ITEM, 404);
        send(operator, delete(ofMine + "/" + general), null, 404);
        send(admin, put(GENERAL + "/" + spaced), ITEM, 404);
        send(operator, put(GENERAL + "/" + general), ITEM, 403);
        send(operator, delete(GENERAL + "/" + general), null, 403);

        String changed = ITEM.replace("30", "45");
        assertThat(send(admin, put(GENERAL + "/" + general), changed, 200).path("every_days").asInt()).isEqualTo(45);
        assertThat(send(operator, put(ofMine + "/" + spaced), changed, 200).path("every_days").asInt()).isEqualTo(45);

        // La orden ya generada se conserva al borrar su ítem.
        UUID work = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO work_item (work_item_id, space_id, title, description, status, priority, created_by, plan_item_id, source_task)
                VALUES (?, ?, 'Revisar luminarias', '', 'todo', 'medium', ?, ?, 'maintenance_plan')
                """).param(work).param(mine).param(admin.id()).param(UUID.fromString(spaced)).update();
        send(operator, delete(ofMine + "/" + spaced), null, 204);
        send(admin, delete(GENERAL + "/" + general), null, 204);

        assertThat(jdbc.sql("SELECT count(*) FROM work_item WHERE work_item_id = ? AND plan_item_id IS NULL "
                + "AND source_task = 'maintenance_plan'").param(work).query(Integer.class).single()).isEqualTo(1);
        assertThat(jdbc.sql("SELECT count(*) FROM audit_log WHERE entity_type = 'maintenance_plan_item' AND entity_id::text IN (?, ?)")
                .param(general).param(spaced).query(Integer.class).single()).isEqualTo(6);
    }

    private JsonNode send(SessionFixture.Person person, MockHttpServletRequestBuilder request, String body, int expected) throws Exception {
        request.cookie(new Cookie("__Host-session", person.token())).header("Origin", "http://localhost:5173").header("X-CSRF-Token", "t");
        if (body != null) {
            request.contentType(MediaType.APPLICATION_JSON).content(body);
        }
        var response = mvc.perform(request).andReturn().getResponse();
        assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(expected);
        return json.readTree(response.getContentAsString().isEmpty() ? "{}" : response.getContentAsString());
    }
}
