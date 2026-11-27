package pe.edu.pucp.tesis.spazia.devices.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import pe.edu.pucp.tesis.spazia.devices.LocalAlarms;
import pe.edu.pucp.tesis.spazia.telemetry.IngestFixture;

/** FE-100 y F-02: la alerta abierta emite el aviso local una vez por episodio y su cierre devuelve la pantalla al estado normal. */
@SpringBootTest
class LocalAlarmsTest {

    @Autowired
    LocalAlarms alarms;

    @Autowired
    JdbcClient jdbc;

    private List<String> kinds(UUID alert) {
        return jdbc.sql("SELECT kind FROM command WHERE origin_kind = 'system' AND origin_id = ? ORDER BY created_at, kind")
                .param(alert).query(String.class).list();
    }

    @Test
    @DisplayName("FE-100: abrir emite aviso y sonido, cerrar emite clear_display y la reentrega no duplica ninguna orden")
    void openThenCloseIsIdempotentPerEpisode() {
        IngestFixture fx = new IngestFixture(jdbc);
        UUID space = fx.space(1);
        UUID node = fx.node(space);
        UUID alert = UUID.randomUUID();

        assertThat(alarms.raise(space, alert, "critical", "Radiación UV extrema: busque sombra", true)).isEqualTo(2);
        assertThat(alarms.raise(space, alert, "critical", "Radiación UV extrema: busque sombra", true)).isZero();
        assertThat(kinds(alert)).containsExactlyInAnyOrder("display_message", "play_sound");

        assertThat(alarms.clear(space, alert)).isEqualTo(1);
        assertThat(alarms.clear(space, alert)).isZero();
        assertThat(kinds(alert)).containsExactlyInAnyOrder("display_message", "play_sound", "clear_display");
        assertThat(jdbc.sql("SELECT count(DISTINCT node_id) FROM command WHERE origin_id = ?").param(alert).query(Long.class).single())
                .isEqualTo(1L);
        assertThat(jdbc.sql("SELECT node_id FROM command WHERE origin_id = ? LIMIT 1").param(alert).query(UUID.class).single())
                .isEqualTo(node);
        assertThat(jdbc.sql("""
                SELECT count(*) FROM audit_log WHERE action = 'command.issue' AND actor_kind = 'system'
                  AND entity_id IN (SELECT command_id FROM command WHERE origin_id = ?)
                """).param(alert).query(Long.class).single()).isEqualTo(3L);
    }
}
