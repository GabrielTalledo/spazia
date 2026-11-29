package pe.edu.pucp.tesis.spazia.devices.internal.models;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import pe.edu.pucp.tesis.spazia.audit.AuditTrail;
import pe.edu.pucp.tesis.spazia.shared.Actor;
import tools.jackson.databind.JsonNode;

/**
 * Alta y consulta de las actualizaciones del agente por etapas (FE-57, SPEC-023 R17, R18): solo una versión aprobada y firmada, y el
 * primer trabajo va solo a la primera etapa, que hace de canario.
 */
@Service
class AgentDeploymentService {

    private final JdbcClient jdbc;
    private final ReleaseStore releases;
    private final AgentDeploymentProgress progress;
    private final ModelProperties props;
    private final AuditTrail audit;
    private final Clock clock;
    private final SecureRandom random = new SecureRandom();

    AgentDeploymentService(JdbcClient jdbc, ReleaseStore releases, AgentDeploymentProgress progress, ModelProperties props,
                           AuditTrail audit, Clock clock) {
        this.jdbc = jdbc;
        this.releases = releases;
        this.progress = progress;
        this.props = props;
        this.audit = audit;
        this.clock = clock;
    }

    @Transactional
    Map<String, Object> create(JsonNode body, Actor actor) {
        String version = body.path("version").asString("");
        if (version.isBlank()) {
            throw ModelError.invalid("version", "Indica la versión del agente.");
        }
        String promotion = body.path("promotion").asString("auto");
        if (!"auto".equals(promotion) && !"manual".equals(promotion)) {
            throw ModelError.invalid("promotion", "La promoción es automática o manual.");
        }
        List<List<UUID>> stages = body.has("stages") ? parseStages(body.path("stages")) : defaultStages();
        ReleaseStore.Release release = approvedRelease(version);
        stages.forEach(stage -> stage.forEach(this::requireFreeNode));
        UUID id = new UUID((clock.millis() << 16) | 0x7000L | random.nextInt(0x1000),
                0x8000000000000000L | (random.nextLong() >>> 2));
        jdbc.sql("""
                INSERT INTO agent_deployment (agent_deployment_id, agent_release_id, state, requested_by, created_at, promotion,
                                              current_stage)
                VALUES (?, ?, 'in_progress', ?, ?, ?, 1)
                """).params(id, release.id(), actor.userId(), clock.instant().atOffset(ZoneOffset.UTC), promotion).update();
        for (int i = 0; i < stages.size(); i++) {
            jdbc.sql("""
                    INSERT INTO agent_deployment_stage (agent_deployment_id, stage, status, total_count) VALUES (?, ?, 'pending', ?)
                    """).params(id, i + 1, stages.get(i).size()).update();
            for (UUID node : stages.get(i)) {
                jdbc.sql("INSERT INTO agent_deployment_node (agent_deployment_id, node_id, stage) VALUES (?, ?, ?)")
                        .params(id, node, i + 1).update();
            }
        }
        audit.user("agent_deployment.create", "agent_deployment", id, null, actor.userId(), Map.of("version", version,
                "promotion", promotion, "node_ids", stages.stream().flatMap(List::stream).map(UUID::toString).toList()));
        // Al final: si el trabajo no se puede crear, la transacción no deja un despliegue sin trabajo.
        progress.startStage(id, release.id(), 1, stages.get(0));
        return view(id);
    }

    List<Map<String, Object>> list() {
        return jdbc.sql("SELECT agent_deployment_id FROM agent_deployment ORDER BY created_at DESC, agent_deployment_id DESC")
                .query(UUID.class).list().stream().map(this::view).toList();
    }

    Map<String, Object> get(UUID id) {
        requireExists(id);
        return view(id);
    }

    /** R11: solo con {@code awaiting_promotion}; inicia la etapa siguiente (409 {@code deployment_not_awaiting}). */
    @Transactional
    Map<String, Object> promote(UUID id, Actor actor) {
        requireExists(id);
        UUID release = progress.lock(id, false).orElseThrow(() -> ModelError.conflictCode("deployment_not_awaiting"));
        String state = jdbc.sql("SELECT state FROM agent_deployment WHERE agent_deployment_id = ?").param(id).query(String.class)
                .single();
        if (!"awaiting_promotion".equals(state)) {
            throw ModelError.conflictCode("deployment_not_awaiting");
        }
        progress.promote(id, release);
        audit.user("agent_deployment.promote", "agent_deployment", id, null, actor.userId(), Map.of());
        return view(id);
    }

    /** R11: el {@code admin} aborta en cualquier momento antes del final ({@code abort_reason = manual}). */
    @Transactional
    Map<String, Object> abort(UUID id, Actor actor) {
        requireExists(id);
        progress.lock(id, false).orElseThrow(() -> ModelError.conflictCode("deployment_finished"));
        progress.abort(id, "manual", actor.userId());
        return view(id);
    }

    private void requireExists(UUID id) {
        if (!jdbc.sql("SELECT EXISTS (SELECT 1 FROM agent_deployment WHERE agent_deployment_id = ?)").param(id).query(Boolean.class)
                .single()) {
            throw ModelError.notFound();
        }
    }

    /** Vista del contrato {@code AgentDeployment}; {@code rolled_back} se expone como {@code failed} (DPR-086, H4). */
    private Map<String, Object> view(UUID id) {
        List<AgentDeploymentProgress.Node> nodes = progress.nodes(id);
        Map<Integer, Map<String, Object>> stageRows = new LinkedHashMap<>();
        jdbc.sql("""
                SELECT stage, status, failed_count, total_count FROM agent_deployment_stage WHERE agent_deployment_id = ? ORDER BY stage
                """).param(id).query((rs, n) -> {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("status", rs.getString("status"));
            row.put("failed_count", rs.getInt("failed_count"));
            row.put("total_count", rs.getInt("total_count"));
            stageRows.put(rs.getInt("stage"), row);
            return row;
        }).list();
        Map<Integer, List<UUID>> byStage = new LinkedHashMap<>();
        nodes.forEach(n -> byStage.computeIfAbsent(n.stage(), s -> new ArrayList<>()).add(n.nodeId()));
        List<Map<String, Object>> stages = new ArrayList<>();
        byStage.forEach((stage, ids) -> {
            Map<String, Object> s = new LinkedHashMap<>();
            s.put("stage", stage);
            s.put("node_ids", ids);
            s.putAll(stageRows.getOrDefault(stage, Map.of()));
            stages.add(s);
        });
        // Los nodos de una etapa aún sin trabajo no tienen ejecución que informar (R12): solo aparecen en stages[].node_ids.
        List<Map<String, Object>> nodeViews = nodes.stream().filter(n -> n.jobId() != null && !"pending".equals(n.status()))
                .map(n -> Map.<String, Object>of("node_id", n.nodeId(), "stage", n.stage(), "status", apiStatus(n.status())))
                .toList();
        return jdbc.sql("""
                SELECT r.version, d.state, d.promotion, d.current_stage, d.abort_threshold_pct, d.abort_reason
                FROM agent_deployment d JOIN agent_release r ON r.agent_release_id = d.agent_release_id
                WHERE d.agent_deployment_id = ?
                """).param(id).query((rs, n) -> {
            Map<String, Object> v = new LinkedHashMap<>();
            v.put("agent_deployment_id", id);
            v.put("version", rs.getString("version"));
            v.put("stages", stages);
            v.put("abort_failure_ratio", props.jobs().abortThreshold());
            v.put("state", rs.getString("state"));
            v.put("promotion", rs.getString("promotion"));
            v.put("current_stage", rs.getObject("current_stage", Integer.class));
            v.put("abort_threshold_pct", rs.getInt("abort_threshold_pct"));
            v.put("abort_reason", rs.getString("abort_reason"));
            v.put("nodes", nodeViews);
            return v;
        }).single();
    }

    /** Estado del nodo con el enumerado cerrado del contrato (R12): el regreso del agente cuenta y se muestra como falla. */
    static String apiStatus(String status) {
        return switch (status) {
            case "rolled_back" -> "failed";
            case "superseded" -> "aborted";
            default -> status;
        };
    }

    /** Sin {@code stages}: etapa 1 = nodos vigentes del grupo {@code canary}, etapa 2 = el resto (SPEC-027 §2.1). */
    private List<List<UUID>> defaultStages() {
        List<UUID> canary = new ArrayList<>();
        List<UUID> rest = new ArrayList<>();
        jdbc.sql("SELECT node_id, fleet_group FROM node WHERE status <> 'retired' ORDER BY node_id")
                .query((rs, n) -> ("canary".equals(rs.getString("fleet_group")) ? canary : rest).add(rs.getObject("node_id", UUID.class)))
                .list();
        List<List<UUID>> stages = new ArrayList<>();
        if (!canary.isEmpty()) {
            stages.add(canary);
        }
        if (!rest.isEmpty()) {
            stages.add(rest);
        }
        if (stages.isEmpty()) {
            throw ModelError.invalid("stages", "No hay nodos que actualizar.");
        }
        return stages;
    }

    private static List<List<UUID>> parseStages(JsonNode body) {
        List<List<UUID>> stages = new ArrayList<>();
        Set<UUID> seen = new HashSet<>();
        for (JsonNode stage : body) {
            List<UUID> nodes = new ArrayList<>();
            for (JsonNode node : stage) {
                UUID id;
                try {
                    id = UUID.fromString(node.asString(""));
                } catch (IllegalArgumentException e) {
                    throw ModelError.invalid("stages", "Algún nodo no es válido.");
                }
                if (!seen.add(id)) {
                    throw ModelError.invalid("stages", "Un nodo no puede repetirse entre etapas.");
                }
                nodes.add(id);
            }
            if (nodes.isEmpty()) {
                throw ModelError.invalid("stages", "Cada etapa necesita al menos un nodo.");
            }
            stages.add(nodes);
        }
        if (stages.isEmpty()) {
            throw ModelError.invalid("stages", "Indica al menos una etapa.");
        }
        return stages;
    }

    private ReleaseStore.Release approvedRelease(String version) {
        UUID id = jdbc.sql("SELECT agent_release_id FROM agent_release WHERE version = ?").param(version).query(UUID.class).optional()
                .orElseThrow(AgentDeploymentService::notApproved);
        ReleaseStore.Release release = releases.lock(ReleaseKind.AGENT, id);
        if (!"approved".equals(release.status()) || release.signature() == null) {
            throw notApproved();
        }
        return release;
    }

    private static ModelError notApproved() {
        return ModelError.conflict("version", "Solo se despliega una versión del agente aprobada y firmada.");
    }

    private void requireFreeNode(UUID node) {
        String status = jdbc.sql("SELECT status FROM node WHERE node_id = ? FOR UPDATE").param(node).query(String.class).optional()
                .orElseThrow(ModelError::notFound);
        if ("retired".equals(status)) {
            throw ModelError.notFound();
        }
        boolean busy = jdbc.sql("""
                SELECT EXISTS (SELECT 1 FROM agent_deployment d JOIN agent_deployment_node n
                    ON n.agent_deployment_id = d.agent_deployment_id WHERE d.finished_at IS NULL AND n.node_id = ?)
                """).param(node).query(Boolean.class).single();
        if (busy) {
            throw ModelError.conflict("stages", "Un nodo ya tiene una actualización en curso.");
        }
    }
}
