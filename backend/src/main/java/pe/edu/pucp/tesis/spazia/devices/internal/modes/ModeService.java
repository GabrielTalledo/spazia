package pe.edu.pucp.tesis.spazia.devices.internal.modes;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import pe.edu.pucp.tesis.spazia.audit.AuditTrail;
import pe.edu.pucp.tesis.spazia.devices.NodeModeChanged;
import pe.edu.pucp.tesis.spazia.devices.api.NodeModes;
import pe.edu.pucp.tesis.spazia.devices.internal.NodeCommandIssuer;
import pe.edu.pucp.tesis.spazia.devices.internal.fleet.FleetError;
import tools.jackson.databind.json.JsonMapper;

/**
 * Modos del nodo por nodo o por espacio (FE-59; SPEC-027 R14 y R16; D-06, D-28): guarda el modo y su origen, escribe {@code mode} y
 * {@code mode_profile} en el deseado del Shadow {@code config} y envía {@code set_mode} para efecto inmediato. El modo de un espacio no
 * pisa el modo propio fijado por nodo (R16) ni toca nodos en cuarentena o retirados.
 */
@Service
class ModeService implements NodeModes {

    private static final Logger LOG = LoggerFactory.getLogger(ModeService.class);

    record Target(UUID nodeId, UUID spaceId, String status, String quarantine, String mode, String modeSource, Instant changedAt) {
    }

    record Skipped(UUID nodeId, String reason) {
    }

    record SpaceResult(UUID spaceId, String mode, List<Target> nodes, List<Skipped> skipped) {
    }

    private final JdbcClient jdbc;
    private final ModeProfiles profiles;
    private final ModeShadow shadow;
    private final NodeCommandIssuer commands;
    private final AuditTrail audit;
    private final ApplicationEventPublisher events;
    private final JsonMapper json;
    private final Clock clock;

    ModeService(JdbcClient jdbc, ModeProfiles profiles, ModeShadow shadow, NodeCommandIssuer commands, AuditTrail audit,
                ApplicationEventPublisher events, JsonMapper json, Clock clock) {
        this.jdbc = jdbc;
        this.profiles = profiles;
        this.shadow = shadow;
        this.commands = commands;
        this.audit = audit;
        this.events = events;
        this.json = json;
        this.clock = clock;
    }

    Optional<Target> target(UUID nodeId) {
        return jdbc.sql(SELECT + " WHERE n.node_id = ?").param(nodeId).query((rs, i) -> map(rs)).optional();
    }

    /** {@code setNodeMode}: modo propio del nodo; 409 {@code node_retired} o {@code node_quarantined}. */
    @Transactional
    Target setNodeMode(Target node, String mode, String reason, UUID actor) {
        if ("retired".equals(node.status())) {
            throw FleetError.conflict("node_retired");
        }
        if (node.quarantine() != null) {
            throw FleetError.conflict("node_quarantined");
        }
        return apply(node, mode, "node", reason, actor);
    }

    /** {@code setSpaceMode}: aplica a los nodos vigentes del espacio sin modo propio y devuelve los omitidos con su motivo. */
    @Transactional
    SpaceResult setSpaceMode(UUID spaceId, String mode, String reason, UUID actor) {
        List<Target> applied = new ArrayList<>();
        List<Skipped> skipped = new ArrayList<>();
        List<Target> nodes = jdbc.sql(SELECT + " WHERE a.space_id = ? ORDER BY n.node_id FOR UPDATE OF n").param(spaceId)
                .query((rs, i) -> map(rs)).list();
        for (Target node : nodes) {
            if ("retired".equals(node.status())) {
                skipped.add(new Skipped(node.nodeId(), "retired"));
            } else if (node.quarantine() != null) {
                skipped.add(new Skipped(node.nodeId(), "quarantined"));
            } else if ("node".equals(node.modeSource())) {
                skipped.add(new Skipped(node.nodeId(), "node_override"));
            } else {
                applied.add(apply(node, mode, "space", reason, actor));
            }
        }
        return new SpaceResult(spaceId, mode, applied, skipped);
    }

    private Target apply(Target node, String mode, String source, String reason, UUID actor) {
        ModeProfiles.Profile profile = profiles.find(mode).orElseThrow(FleetError::notFound);
        Instant now = clock.instant();
        jdbc.sql("UPDATE node SET mode = ?, mode_source = ?, mode_changed_at = ? WHERE node_id = ?")
                .params(mode, source, now.atOffset(ZoneOffset.UTC), node.nodeId()).update();
        shadow.publish(node.nodeId(), mode, profile);
        // La orden acelera el cambio; si no llega, el nodo lo toma igual del Shadow al reconectar (D-07).
        commands.issue(node.nodeId(), node.spaceId(), "set_mode", json.createObjectNode().put("mode", mode),
                actor == null ? "system" : "user", actor == null ? node.nodeId() : actor);
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("mode", mode);
        detail.put("source", source);
        detail.put("previous_mode", node.mode());
        detail.put("profile_version", profile.version());
        if (reason != null && !reason.isBlank()) {
            detail.put("reason", reason);
        }
        if (actor == null) {
            audit.system("node.mode_changed", "node", node.nodeId(), node.spaceId(), detail);
        } else {
            audit.user("node.mode_changed", "node", node.nodeId(), node.spaceId(), actor, detail);
        }
        events.publishEvent(new NodeModeChanged(node.nodeId(), mode, source));
        LOG.info("Modo del nodo {} → {} (origen {})", node.nodeId(), mode, source);
        return new Target(node.nodeId(), node.spaceId(), node.status(), node.quarantine(), mode, source, now);
    }

    @Override
    public Optional<Mode> current(UUID nodeId) {
        return target(nodeId).map(t -> Mode.valueOf(t.mode().toUpperCase(Locale.ROOT)));
    }

    /** Puerto de {@code operations} (planes de mantenimiento): modo propio del nodo; idempotente si ya está en ese modo. */
    @Override
    @Transactional
    public void request(UUID actorId, UUID nodeId, Mode mode, String reason) {
        Target node = target(nodeId).orElseThrow(FleetError::notFound);
        String code = mode.name().toLowerCase(Locale.ROOT);
        if (code.equals(node.mode()) && "node".equals(node.modeSource())) {
            return;
        }
        setNodeMode(node, code, reason, actorId);
    }

    private static final String SELECT = """
            SELECT n.node_id, a.space_id, n.status, n.quarantine_state, n.mode, n.mode_source, n.mode_changed_at
            FROM node n LEFT JOIN node_assignment a ON a.node_id = n.node_id AND a.valid @> now()
            """;

    private static Target map(java.sql.ResultSet rs) throws java.sql.SQLException {
        java.time.OffsetDateTime at = rs.getObject("mode_changed_at", java.time.OffsetDateTime.class);
        return new Target(rs.getObject("node_id", UUID.class), rs.getObject("space_id", UUID.class), rs.getString("status"),
                rs.getString("quarantine_state"), rs.getString("mode"), rs.getString("mode_source"),
                at == null ? null : at.toInstant());
    }
}
