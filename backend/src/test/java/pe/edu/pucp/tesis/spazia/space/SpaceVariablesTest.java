package pe.edu.pucp.tesis.spazia.space;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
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
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;
import pe.edu.pucp.tesis.spazia.devices.HandlerResult;
import pe.edu.pucp.tesis.spazia.devices.NodeMessageHandler;
import pe.edu.pucp.tesis.spazia.devices.RejectReason;
import pe.edu.pucp.tesis.spazia.telemetry.IngestFixture;

/** FE-82 (SPEC-006 R17, DLT-037): habilitar variables por espacio; solo el administrador escribe. */
@SpringBootTest
@AutoConfigureMockMvc
class SpaceVariablesTest {

    private static final String ORIGIN = "http://localhost:5173";

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    TransactionTemplate tx;

    @Autowired
    List<NodeMessageHandler> handlers;

    private MockHttpServletResponse putVariable(UUID space, String code, boolean enabled, String role) throws Exception {
        return mvc.perform(put("/api/v1/spaces/{s}/variables/{c}", space, code)
                        .with(user("persona").roles(role))
                        .header("Origin", ORIGIN).header("X-CSRF-Token", "t")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"%s\",\"enabled\":%s,\"thresholds\":null}".formatted(code, enabled)))
                .andReturn().getResponse();
    }

    private HandlerResult sendUv(IngestFixture fx, UUID node, UUID space, Instant ts) {
        String body = "{\"readings\":[{\"ts\":\"%s\",\"values\":{\"uv_index\":{\"mean\":3.0,\"min\":2.5,\"max\":3.5,\"n\":6}}}]}"
                .formatted(ts);
        NodeMessageHandler readings = IngestFixture.handler(handlers, "readings");
        return tx.execute(s -> readings.handle(fx.message(node, space, "readings", ts.plusSeconds(61), IngestFixture.uuid7(),
                ts.plusSeconds(60), "periodic", body)));
    }

    @Test
    @DisplayName("R17: el administrador habilita una variable y la ingesta la acepta; al deshabilitarla se rechaza con variable_not_enabled")
    void r17EnableThenDisableVariable() throws Exception {
        IngestFixture fx = new IngestFixture(jdbc);
        UUID space = fx.space(1);
        UUID node = fx.node(space);
        Instant ts = Instant.now().truncatedTo(ChronoUnit.HOURS).minus(2, ChronoUnit.HOURS);

        assertThat(sendUv(fx, node, space, ts).rejected()).containsExactly(RejectReason.VARIABLE_NOT_ENABLED);
        assertThat(putVariable(space, "uv_index", true, "admin").getStatus()).isEqualTo(200);
        assertThat(sendUv(fx, node, space, ts.plusSeconds(60)).created()).isEqualTo(1);

        MockHttpServletResponse list = mvc.perform(get("/api/v1/spaces/{s}/variables", space).with(user("persona").roles("admin")))
                .andReturn().getResponse();
        assertThat(list.getStatus()).isEqualTo(200);
        assertThat(list.getContentAsString()).contains("\"code\":\"uv_index\"");

        assertThat(putVariable(space, "uv_index", false, "admin").getStatus()).isEqualTo(200);
        assertThat(sendUv(fx, node, space, ts.plusSeconds(120)).rejected()).containsExactly(RejectReason.VARIABLE_NOT_ENABLED);
    }

    @Test
    @DisplayName("DLT-037: el operador no cambia variables (403 con problema RFC 9457) y una variable desconocida es 404")
    void dlt037OperatorCannotWrite() throws Exception {
        UUID space = new IngestFixture(jdbc).space(1);
        MockHttpServletResponse denied = putVariable(space, "uv_index", true, "operator");
        assertThat(denied.getStatus()).isEqualTo(403);
        assertThat(denied.getContentType()).contains("application/problem+json");
        assertThat(jdbc.sql("SELECT count(*) FROM space_variable WHERE space_id = ? AND variable_id = 3").param(space)
                .query(Long.class).single()).isZero();
        assertThat(putVariable(space, "co2", true, "admin").getStatus()).isEqualTo(404);
    }
}
