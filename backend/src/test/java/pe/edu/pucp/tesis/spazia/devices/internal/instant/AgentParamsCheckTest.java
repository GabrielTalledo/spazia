package pe.edu.pucp.tesis.spazia.devices.internal.instant;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/** SPEC-024 R2 (FE-67): un parámetro fuera del rango que publica el agente se señala con su puntero. */
class AgentParamsCheckTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Test
    @DisplayName("R2: every_s=1 con mínimo 5 del agente da la violación en /vision/every_s")
    void belowAgentMinimum() throws Exception {
        var schema = JSON.readTree("{\"properties\":{\"every_s\":{\"minimum\":5,\"maximum\":600},\"mode\":{\"enum\":[\"a\",\"b\"]}}}");
        var vision = JSON.readTree("{\"every_s\":1,\"mode\":\"a\"}");
        var out = AgentParamsCheck.validate(vision, schema);
        assertThat(out).hasSize(1);
        assertThat(out.get(0).pointer()).isEqualTo("/vision/every_s");
        assertThat(AgentParamsCheck.validate(JSON.readTree("{\"every_s\":30,\"mode\":\"b\"}"), schema)).isEmpty();
    }
}
