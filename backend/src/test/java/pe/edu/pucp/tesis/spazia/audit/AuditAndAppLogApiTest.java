package pe.edu.pucp.tesis.spazia.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import jakarta.servlet.http.Cookie;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import pe.edu.pucp.tesis.spazia.audit.SessionFixture.Person;
import pe.edu.pucp.tesis.spazia.shared.logging.TraceIds;
import pe.edu.pucp.tesis.spazia.telemetry.IngestFixture;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * FE-91, FE-112, DLT-019, DLT-020, AP-17, CP-27: auditoría de solo inserción con filtros, y búsqueda de registros por correlación o
 * mensaje donde el operador solo ve sus espacios. Los registros llegan por el escritor asíncrono real (cola, lote y tabla).
 */
@SpringBootTest(properties = "spazia.logging.app-log.flush-ms=100")
@AutoConfigureMockMvc
class AuditAndAppLogApiTest {

    private static final Logger LOG = LoggerFactory.getLogger("pe.edu.pucp.tesis.spazia.devices.internal.IngestPipeline");

    @Autowired
    MockMvc mvc;
    @Autowired
    JdbcClient jdbc;
    @Autowired
    AuditTrail trail;

    private final JsonMapper json = JsonMapper.builder().build();

    private JsonNode call(String url, Person who, int status) throws Exception {
        var res = mvc.perform(get(url).cookie(new Cookie("__Host-session", who.token()))).andReturn().getResponse();
        assertThat(res.getStatus()).as(url).isEqualTo(status);
        return json.readTree(res.getContentAsString());
    }

    @Test
    @DisplayName("DLT-019: UPDATE y DELETE sobre audit_log se rechazan; la consulta filtra por actor, acción y espacio y solo la ve admin")
    void auditIsAppendOnlyAndFilterable() throws Exception {
        UUID space = new IngestFixture(jdbc).space(1);
        Person admin = SessionFixture.create(jdbc, "admin");
        Person operator = SessionFixture.create(jdbc, "operator", space);
        String action = "prueba.f306." + UUID.randomUUID();
        trail.user(action, "space", space, space, operator.id(), Map.of("reason", "motivo claro"));
        trail.system("otra.accion", "space", space, space, Map.of());

        assertThatThrownBy(() -> jdbc.sql("UPDATE audit_log SET action = 'x' WHERE space_id = ?").param(space).update())
                .isInstanceOf(DataAccessException.class);
        assertThatThrownBy(() -> jdbc.sql("DELETE FROM audit_log WHERE space_id = ?").param(space).update())
                .isInstanceOf(DataAccessException.class);

        JsonNode page = call("/api/v1/audit-logs?action=" + action + "&actor_id=" + operator.id() + "&space_id=" + space, admin, 200);
        assertThat(page.path("items")).hasSize(1);
        assertThat(page.path("items").get(0).path("reason").asString()).isEqualTo("motivo claro");
        assertThat(call("/api/v1/audit-logs?space_id=" + space + "&limit=1", admin, 200).path("next_cursor").isNull()).isFalse();
        assertThat(call("/api/v1/audit-logs?space_id=" + space + "&to=2000-01-01T00:00:00Z", admin, 200).path("items")).isEmpty();
        call("/api/v1/audit-logs", operator, 403);
    }

    @Test
    @DisplayName("CP-27: el registro con el mismo traceparent aparece por correlation_id, traceparent y msg_id; el operador solo ve su espacio")
    void logSearchFollowsTraceparentAndScopesOperator() throws Exception {
        IngestFixture fx = new IngestFixture(jdbc);
        UUID mine = fx.space(1);
        UUID other = fx.space(1);
        Person admin = SessionFixture.create(jdbc, "admin");
        Person operator = SessionFixture.create(jdbc, "operator", mine);
        String traceId = UUID.randomUUID().toString().replace("-", "");
        String traceparent = "00-" + traceId + "-00f067aa0ba902b7-01";
        UUID msg = UUID.randomUUID();
        for (UUID space : new UUID[] {mine, other}) {
            MDC.put("traceparent", traceparent);
            MDC.put("msg_id", msg.toString());
            MDC.put("space_id", space.toString());
            try {
                LOG.info("mensaje procesado para {}", space);
            } finally {
                MDC.clear();
            }
        }
        waitForRows(traceId, 2);

        JsonNode byTrace = call("/api/v1/app-logs?correlation_id=" + traceId, admin, 200);
        assertThat(byTrace.path("items")).hasSize(2);
        assertThat(byTrace.path("items").get(0).path("traceparent").asString()).isEqualTo(traceparent);
        assertThat(call("/api/v1/app-logs?correlation_id=" + traceparent, admin, 200).path("items")).hasSize(2);
        assertThat(call("/api/v1/app-logs?msg_id=" + msg, admin, 200).path("items")).hasSize(2);

        JsonNode scoped = call("/api/v1/app-logs?correlation_id=" + traceId, operator, 200);
        assertThat(scoped.path("items")).hasSize(1);
        assertThat(scoped.path("items").get(0).path("space_id").asString()).isEqualTo(mine.toString());
        call("/api/v1/app-logs?correlation_id=" + traceId + "&space_id=" + other, operator, 403);
        call("/api/v1/app-logs?correlation_id=no-es-un-id", admin, 400);
        call("/api/v1/app-logs?correlation_id=" + traceId, SessionFixture.create(jdbc, "user"), 403);
    }

    private void waitForRows(String traceId, int expected) throws InterruptedException {
        UUID corr = TraceIds.parse(traceId);
        for (int i = 0; i < 50; i++) {
            Integer n = jdbc.sql("SELECT count(*) FROM app_log WHERE correlation_id = ?").param(corr).query(Integer.class).single();
            if (n >= expected) {
                return;
            }
            Thread.sleep(100);
        }
        throw new AssertionError("el escritor asíncrono no volcó los registros de " + traceId);
    }
}
