package pe.edu.pucp.tesis.spazia.alerting.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import jakarta.servlet.http.Cookie;
import java.util.UUID;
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
import pe.edu.pucp.tesis.spazia.telemetry.IngestFixture;
import tools.jackson.databind.json.JsonMapper;

/** Reglas de destinatarios (FE-43, FE-108, RF-13): horario silencioso opcional (22:00 a 07:00, DLT-015) y persona concreta. */
@SpringBootTest
@AutoConfigureMockMvc
class RecipientRuleApiIT {

    @Autowired
    MockMvc mvc;
    @Autowired
    JdbcClient jdbc;
    @Autowired
    JsonMapper json;

    @Test
    void ruleWithoutQuietHoursTakesDefaultsAndExplicitNullIsRejected() throws Exception {
        UUID space = new IngestFixture(jdbc).space(1);
        SessionFixture.Person admin = SessionFixture.create(jdbc, "admin");
        String body = """
                {"stage":"initial","min_severity":"high","target_role":"admin","channel":"platform","enabled":false}
                """;

        var created = call(admin, post(rules(space)), body);
        assertThat(created.getStatus()).isEqualTo(201);
        var rule = json.readTree(created.getContentAsString());
        assertThat(rule.path("quiet_start").asString()).isEqualTo("22:00");
        assertThat(rule.path("quiet_end").asString()).isEqualTo("07:00");

        assertThat(call(admin, post(rules(space)), body.replace("{", "{\"quiet_start\":null,")).getStatus()).isEqualTo(400);
    }

    @Test
    void targetPersonAndQuietFlagAreStoredAndReturned() throws Exception {
        UUID space = new IngestFixture(jdbc).space(1);
        SessionFixture.Person admin = SessionFixture.create(jdbc, "admin");
        UUID assigned = SessionFixture.create(jdbc, "operator", space).id();
        UUID outsider = SessionFixture.create(jdbc, "operator").id();
        String body = """
                {"stage":"initial","min_severity":"medium","target_role":"operator","channel":"platform","enabled":true,
                 "quiet_enabled":false,"target_user_id":"%s"}
                """;

        assertThat(call(admin, post(rules(space)), body.formatted(outsider)).getStatus()).isEqualTo(400);
        var created = call(admin, post(rules(space)), body.formatted(assigned));
        assertThat(created.getStatus()).isEqualTo(201);
        String id = json.readTree(created.getContentAsString()).path("recipient_rule_id").asString();

        var listed = json.readTree(call(admin, get(rules(space)), null).getContentAsString()).path(0);
        assertThat(listed.path("target_user_id").asString()).isEqualTo(assigned.toString());
        assertThat(listed.path("quiet_enabled").asBoolean()).isFalse();

        String cleared = body.replace("\"%s\"", "null").replace("false", "true");
        var patched = json.readTree(call(admin, patch(rules(space) + "/" + id), cleared).getContentAsString());
        assertThat(patched.path("target_user_id").isNull()).isTrue();
        assertThat(patched.path("quiet_enabled").asBoolean()).isTrue();
        assertThat(jdbc.sql("SELECT count(*) FROM recipient_rule WHERE space_id = ? AND target_user_id IS NULL AND quiet_enabled")
                .param(space).query(Integer.class).single()).isEqualTo(1);
    }

    private static String rules(UUID space) {
        return "/api/v1/spaces/" + space + "/recipient-rules";
    }

    private MockHttpServletResponse call(SessionFixture.Person person, MockHttpServletRequestBuilder request, String body)
            throws Exception {
        request.header("Origin", "http://localhost:5173").cookie(new Cookie("__Host-session", person.token()))
                .header("X-CSRF-Token", "t");
        if (body != null) {
            request.contentType(MediaType.APPLICATION_JSON).content(body);
        }
        return mvc.perform(request).andReturn().getResponse();
    }
}
