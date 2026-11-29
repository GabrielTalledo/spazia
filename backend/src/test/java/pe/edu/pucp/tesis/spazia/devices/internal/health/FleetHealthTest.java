package pe.edu.pucp.tesis.spazia.devices.internal.health;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import pe.edu.pucp.tesis.spazia.devices.LocalAlarms;
import pe.edu.pucp.tesis.spazia.telemetry.IngestFixture;

/** FE-60 / SPEC-027 R13 e INV-05: conteos exactos de una flota mixta por espacio; los nodos {@code retired} no cuentan. */
@SpringBootTest
class FleetHealthTest {

    @Autowired
    JdbcClient jdbc;

    @Autowired
    FleetHealthQuery query;

    @Autowired
    LocalAlarms alarms;

    @Test
    @DisplayName("R13: 6 en línea, 1 fuera, 1 con alarma, 1 desactualizado, 1 por vencer, 1 en cuarentena; el retirado no cuenta")
    void mixedFleetCountsExactly() {
        String latest = approvedRelease();
        // Un espacio admite un solo nodo vigente (ex_node_assignment_space): la flota mixta ocupa varios espacios.
        IngestFixture fixture = new IngestFixture(jdbc);
        Set<UUID> mine = new HashSet<>();
        UUID alarm = node(fixture, mine);
        alarms.raise(spaceOf(alarm), UUID.randomUUID(), "warning", "Aforo alto", false);
        UUID[] online = {node(fixture, mine), node(fixture, mine)};
        UUID offline = node(fixture, mine);
        UUID outdated = node(fixture, mine);
        UUID expiring = node(fixture, mine);
        UUID quarantined = node(fixture, mine);
        UUID retired = node(fixture, mine);
        UUID elsewhere = fixture.node(fixture.space(1));

        for (UUID n : new UUID[] {alarm, online[0], online[1], outdated, expiring, quarantined, retired, elsewhere}) {
            jdbc.sql("UPDATE node SET last_seen_at = now(), agent_version = ? WHERE node_id = ?").param(latest).param(n).update();
        }
        jdbc.sql("UPDATE node SET last_seen_at = now() - interval '1 hour', agent_version = ? WHERE node_id = ?")
                .param(latest).param(offline).update();
        jdbc.sql("UPDATE node SET agent_version = '0.0.1' WHERE node_id = ?").param(outdated).update();
        jdbc.sql("UPDATE node SET quarantine_state = 'cut', quarantined_at = now() WHERE node_id = ?").param(quarantined).update();
        jdbc.sql("UPDATE node SET status = 'retired', decommissioned_at = now(), quarantine_state = 'cut' WHERE node_id = ?")
                .param(retired).update();
        jdbc.sql("""
                INSERT INTO node_certificate (certificate_id, node_id, status, not_before, not_after, activated_at)
                VALUES (:c, :n, 'active', now() - interval '300 days', now() + interval '10 days', now())
                """).param("c", (UUID.randomUUID().toString() + UUID.randomUUID()).replace("-", "")).param("n", expiring).update();

        FleetHealthQuery.Report report = query.report(mine::contains, false);
        assertThat(report.latestAgentVersion()).contains(latest);
        // El retirado ya no tiene asignación vigente que cuente: 7 espacios con nodo, 1 sin nodos que contar.
        assertThat(report.bySpace()).hasSize(7).allSatisfy(c -> assertThat(mine).contains(c.spaceId()));
        FleetHealthQuery.Counts c = report.total();
        assertThat(c.total()).isEqualTo(7);
        assertThat(c.online()).isEqualTo(6);
        assertThat(c.offline()).isEqualTo(1);
        assertThat(c.withAlarm()).isEqualTo(1);
        assertThat(c.outdatedAgent()).isEqualTo(1);
        assertThat(c.certExpiring()).isEqualTo(1);
        assertThat(c.quarantined()).isEqualTo(1);
        assertThat(c.maintenance()).isZero();
        // INV-05: el nodo de un espacio ajeno no suma.
        assertThat(report.bySpace()).noneMatch(r -> r.spaceId().equals(spaceOf(elsewhere)));
    }

    private UUID node(IngestFixture fixture, Set<UUID> spaces) {
        UUID space = fixture.space(1);
        spaces.add(space);
        return fixture.node(space);
    }

    private UUID spaceOf(UUID node) {
        return jdbc.sql("SELECT space_id FROM node_assignment WHERE node_id = ?").param(node).query(UUID.class).single();
    }

    /** Versión aprobada con el mayor contador: pasa a ser la última del agente. */
    private String approvedRelease() {
        UUID user = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO app_user (app_user_id, issuer, subject, email, display_name, avatar_color, role, status)
                VALUES (:u, 'test', :u::text, :email, 'Persona', '#112233', 'admin', 'active')
                """).param("u", user).param("email", user + "@example.org").update();
        String version = "9." + (System.nanoTime() % 100000) + ".0";
        jdbc.sql("""
                INSERT INTO agent_release (agent_release_id, version, artifact_key, size_bytes, sha256, min_agent_version, manifest,
                                           signature, signature_verified_at, artifact_status, artifact_verified_at, counter, status,
                                           approved_by, approved_at)
                VALUES (gen_random_uuid(), :v, 'agent/x.tar.gz', 10, :sha, '1.0.0', '\\x00', :sig, now(), 'verified', now(),
                        (SELECT coalesce(max(counter), 0) + 1 FROM agent_release), 'approved', :u, now())
                """).param("v", version).param("sha", "b".repeat(64)).param("sig", new byte[64]).param("u", user).update();
        return version;
    }
}
