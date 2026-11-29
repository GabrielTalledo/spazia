package pe.edu.pucp.tesis.spazia.devices.internal.modes;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;
import pe.edu.pucp.tesis.spazia.devices.DeviceGateway;
import pe.edu.pucp.tesis.spazia.devices.NodeModeChanged;
import pe.edu.pucp.tesis.spazia.devices.internal.fleet.FleetError;
import pe.edu.pucp.tesis.spazia.telemetry.IngestFixture;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** FE-59 / SPEC-027 R14 y R16: el modo del espacio llega a la Shadow con el perfil y no pisa el modo propio del nodo. */
@SpringBootTest
@RecordApplicationEvents
class NodeModeTest {

    @Autowired
    JdbcClient jdbc;

    @Autowired
    ModeService modes;

    @Autowired
    DeviceGateway gateway;

    @Autowired
    ApplicationEvents events;

    private final JsonMapper json = JsonMapper.builder().build();

    @Test
    @DisplayName("R14: el espacio pasa a event → Shadow con mode y el intervalo del perfil, orden set_mode y evento NodeModeChanged")
    void spaceEventWritesProfileToShadow() {
        IngestFixture fixture = new IngestFixture(jdbc);
        UUID space = fixture.space(1);
        UUID node = fixture.node(space);

        ModeService.SpaceResult result = modes.setSpaceMode(space, "event", "Partido de fin de semana", UUID.randomUUID());

        assertThat(result.nodes()).singleElement().satisfies(t -> {
            assertThat(t.mode()).isEqualTo("event");
            assertThat(t.modeSource()).isEqualTo("space");
        });
        int reading = jdbc.sql("SELECT reading_interval_s FROM node_mode_profile WHERE mode = 'event'").query(Integer.class).single();
        JsonNode desired = json.readTree(gateway.readConfigShadow(node).orElseThrow()).path("state").path("desired");
        assertThat(desired.path("mode").asString()).isEqualTo("event");
        assertThat(desired.path("mode_profile").path("reading_interval_s").asInt()).isEqualTo(reading);
        assertThat(desired.path("mode_profile").path("display_template").asString()).isEqualTo("event");
        assertThat(jdbc.sql("SELECT count(*) FROM command WHERE node_id = ? AND kind = 'set_mode' AND params ->> 'mode' = 'event'")
                .param(node).query(Long.class).single()).isEqualTo(1);
        assertThat(events.stream(NodeModeChanged.class).filter(e -> e.nodeId().equals(node)))
                .singleElement().extracting(NodeModeChanged::source).isEqualTo("space");
    }

    @Test
    @DisplayName("R16: un nodo con modo propio maintenance sigue en maintenance cuando su espacio pasa a event; en cuarentena, 409")
    void nodeOverrideSurvivesSpaceChange() {
        IngestFixture fixture = new IngestFixture(jdbc);
        UUID space = fixture.space(1);
        UUID node = fixture.node(space);
        UUID actor = UUID.randomUUID();
        modes.setNodeMode(modes.target(node).orElseThrow(), "maintenance", null, actor);

        ModeService.SpaceResult result = modes.setSpaceMode(space, "event", null, actor);

        assertThat(result.nodes()).isEmpty();
        assertThat(result.skipped()).singleElement().satisfies(s -> {
            assertThat(s.nodeId()).isEqualTo(node);
            assertThat(s.reason()).isEqualTo("node_override");
        });
        assertThat(modes.target(node).orElseThrow().mode()).isEqualTo("maintenance");

        jdbc.sql("UPDATE node SET quarantine_state = 'quarantined', quarantined_at = now() WHERE node_id = ?").param(node).update();
        assertThatThrownBy(() -> modes.setNodeMode(modes.target(node).orElseThrow(), "normal", null, actor))
                .isInstanceOf(FleetError.class).hasFieldOrPropertyWithValue("code", "node_quarantined");
    }
}
