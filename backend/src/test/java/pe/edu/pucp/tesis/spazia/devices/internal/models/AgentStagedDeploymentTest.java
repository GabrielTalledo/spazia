package pe.edu.pucp.tesis.spazia.devices.internal.models;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;
import pe.edu.pucp.tesis.spazia.devices.AgentDeploymentAborted;
import pe.edu.pucp.tesis.spazia.shared.Actor;
import pe.edu.pucp.tesis.spazia.telemetry.IngestFixture;
import tools.jackson.databind.json.JsonMapper;

/** FE-57 / SPEC-027 R8 a R12: despliegue del agente por etapas con el doble de IoT Jobs. */
@SpringBootTest
@RecordApplicationEvents
class AgentStagedDeploymentTest {

    @Autowired
    JdbcClient jdbc;

    @Autowired
    AgentDeploymentService service;

    @Autowired
    AgentDeploymentProgress progress;

    @Autowired
    JobsGateway jobs;

    @Autowired
    ApplicationEvents events;

    private final JsonMapper json = JsonMapper.builder().build();

    @Test
    @DisplayName("R8-R9: 10 nodos (etapa 1: 2, etapa 2: 8) con 1 falla en la etapa 2 → aborted, failure_ratio y trabajo cancelado")
    void oneFailureInStageTwoAborts() {
        Actor admin = admin();
        String version = approvedRelease(admin.userId());
        List<UUID> nodes = nodes(10);
        Map<String, Object> created = service.create(json.readTree(json.writeValueAsString(Map.of("version", version,
                "stages", List.of(nodes.subList(0, 2), nodes.subList(2, 10))))), admin);
        UUID id = (UUID) created.get("agent_deployment_id");
        String stage1 = "tesis-spazia-" + id + "-a1";
        String stage2 = "tesis-spazia-" + id + "-a2";
        assertThat(JobsDouble.targets(jobs, stage1)).containsExactlyElementsOf(nodes.subList(0, 2));
        assertThat(JobsDouble.targets(jobs, stage2)).isEmpty();

        nodes.subList(0, 2).forEach(n -> JobsDouble.report(jobs, stage1, n, "SUCCEEDED", null));
        settle();
        assertThat(JobsDouble.targets(jobs, stage2)).containsExactlyInAnyOrderElementsOf(nodes.subList(2, 10));

        JobsDouble.report(jobs, stage2, nodes.get(2), "FAILED", "health_timeout");
        JobsDouble.report(jobs, stage2, nodes.get(3), "IN_PROGRESS", null);
        settle();

        Map<String, Object> view = service.get(id);
        assertThat(view).containsEntry("state", "aborted").containsEntry("abort_reason", "failure_ratio");
        assertThat(JobsDouble.cancelled(jobs)).contains(stage2);
        // DPR-086: el regreso del agente (rolled_back) se expone como failed; el resto de la etapa queda aborted, nunca deploying.
        assertThat(statusOf(view, nodes.get(2))).isEqualTo("failed");
        assertThat(statusOf(view, nodes.get(3))).isEqualTo("aborted");
        assertThat(jdbc.sql("SELECT count(*) FROM agent_deployment_node WHERE agent_deployment_id = ? AND finished_at IS NULL")
                .param(id).query(Long.class).single()).isZero();
        assertThat(events.stream(AgentDeploymentAborted.class).filter(e -> e.deploymentId().equals(id)))
                .singleElement().extracting(AgentDeploymentAborted::reason).isEqualTo("failure_ratio");
    }

    @Test
    @DisplayName("R11-R12: con promoción manual espera en awaiting_promotion; tras promover, TIMED_OUT → expired y cuenta como falla")
    void manualPromotionWaitsAndTimeoutCountsAsFailure() {
        Actor admin = admin();
        String version = approvedRelease(admin.userId());
        List<UUID> nodes = nodes(3);
        UUID id = (UUID) service.create(json.readTree(json.writeValueAsString(Map.of("version", version, "promotion", "manual",
                "stages", List.of(nodes.subList(0, 1), nodes.subList(1, 3))))), admin).get("agent_deployment_id");
        JobsDouble.report(jobs, "tesis-spazia-" + id + "-a1", nodes.get(0), "SUCCEEDED", null);
        settle();
        assertThat(service.get(id)).containsEntry("state", "awaiting_promotion");
        assertThat(JobsDouble.targets(jobs, "tesis-spazia-" + id + "-a2")).isEmpty();

        assertThat(service.promote(id, admin)).containsEntry("state", "in_progress").containsEntry("current_stage", 2);
        JobsDouble.report(jobs, "tesis-spazia-" + id + "-a2", nodes.get(1), "TIMED_OUT", null);
        settle();
        Map<String, Object> view = service.get(id);
        assertThat(statusOf(view, nodes.get(1))).isEqualTo("expired");
        assertThat(view).containsEntry("state", "aborted").containsEntry("abort_reason", "failure_ratio");
    }

    @Test
    @DisplayName("R11: abortar a mano con la etapa 2 sin empezar → aborted, manual; la etapa 2 queda pending, sin inicio fingido")
    void manualAbortWithUnstartedStage() {
        Actor admin = admin();
        String version = approvedRelease(admin.userId());
        List<UUID> nodes = nodes(4);
        UUID id = (UUID) service.create(json.readTree(json.writeValueAsString(Map.of("version", version,
                "stages", List.of(nodes.subList(0, 2), nodes.subList(2, 4))))), admin).get("agent_deployment_id");

        assertThat(service.abort(id, admin)).containsEntry("state", "aborted").containsEntry("abort_reason", "manual");
        assertThat(stageStatus(id, 1)).isEqualTo("aborted");
        assertThat(stageStatus(id, 2)).isEqualTo("pending");
        assertThat(JobsDouble.cancelled(jobs)).contains("tesis-spazia-" + id + "-a1");
    }

    @Test
    @DisplayName("R8-R9: una falla del grupo de prueba en la etapa 1 de un despliegue de varias etapas → aborted sin crear la etapa 2")
    void automaticAbortInFirstStage() {
        Actor admin = admin();
        String version = approvedRelease(admin.userId());
        List<UUID> nodes = nodes(3);
        UUID id = (UUID) service.create(json.readTree(json.writeValueAsString(Map.of("version", version,
                "stages", List.of(nodes.subList(0, 1), nodes.subList(1, 3))))), admin).get("agent_deployment_id");

        JobsDouble.report(jobs, "tesis-spazia-" + id + "-a1", nodes.get(0), "FAILED", "health_timeout");
        settle();

        assertThat(service.get(id)).containsEntry("state", "aborted").containsEntry("abort_reason", "failure_ratio");
        assertThat(stageStatus(id, 1)).isEqualTo("failed");
        assertThat(stageStatus(id, 2)).isEqualTo("pending");
        assertThat(JobsDouble.targets(jobs, "tesis-spazia-" + id + "-a2")).isEmpty();
    }

    private String stageStatus(UUID id, int stage) {
        return jdbc.sql("SELECT status FROM agent_deployment_stage WHERE agent_deployment_id = ? AND stage = ?").params(id, stage)
                .query(String.class).single();
    }

    /** Dos pasadas: si la tarea programada tiene tomado el despliegue (SKIP LOCKED), la segunda lo atiende. */
    private void settle() {
        progress.refresh(true);
        progress.refresh(true);
    }

    @SuppressWarnings("unchecked")
    private static String statusOf(Map<String, Object> view, UUID node) {
        return ((List<Map<String, Object>>) view.get("nodes")).stream().filter(n -> node.equals(n.get("node_id")))
                .map(n -> (String) n.get("status")).findFirst().orElseThrow();
    }

    private List<UUID> nodes(int count) {
        IngestFixture fixture = new IngestFixture(jdbc);
        List<UUID> nodes = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            nodes.add(fixture.node(fixture.space(1)));
        }
        return nodes;
    }

    private Actor admin() {
        UUID user = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO app_user (app_user_id, issuer, subject, email, display_name, avatar_color, role, status)
                VALUES (:u, 'test', :u::text, :email, 'Persona', '#112233', 'admin', 'active')
                """).param("u", user).param("email", user + "@example.org").update();
        return new Actor(user, "admin");
    }

    private String approvedRelease(UUID user) {
        String version = "9." + (System.nanoTime() % 1000000) + ".0";
        byte[] manifest = json.writeValueAsString(Map.of("kind", "agent", "name", "spazia-agent", "version", version,
                "size_bytes", 10, "sha256", "b".repeat(64), "min_agent_version", "1.0.0")).getBytes(StandardCharsets.UTF_8);
        jdbc.sql("""
                INSERT INTO agent_release (agent_release_id, version, artifact_key, size_bytes, sha256, min_agent_version, manifest,
                                           signature, signature_verified_at, artifact_status, artifact_verified_at, counter, status,
                                           approved_by, approved_at)
                VALUES (gen_random_uuid(), :v, 'agent/x.tar.gz', 10, :sha, '1.0.0', :m, :sig, now(), 'verified', now(),
                        (SELECT coalesce(max(counter), 0) + 1 FROM agent_release), 'approved', :u, now())
                """).param("v", version).param("sha", "b".repeat(64)).param("m", manifest).param("sig", new byte[64])
                .param("u", user).update();
        return version;
    }
}
