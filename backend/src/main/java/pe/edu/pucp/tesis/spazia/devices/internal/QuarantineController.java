package pe.edu.pucp.tesis.spazia.devices.internal;

import jakarta.servlet.http.HttpServletRequest;
import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;
import pe.edu.pucp.tesis.spazia.audit.AuditTrail;
import pe.edu.pucp.tesis.spazia.devices.DeviceGateway;
import pe.edu.pucp.tesis.spazia.devices.NodeQuarantined;
import pe.edu.pucp.tesis.spazia.devices.internal.NodeAccess.Caller;
import pe.edu.pucp.tesis.spazia.devices.internal.quarantine.QuarantineLedger;
import pe.edu.pucp.tesis.spazia.shared.web.ProblemFactory;

/**
 * Corte y reactivación manuales de un nodo (R27, INV-15, DLT-028): {@code quarantineNode} desactiva el certificado y
 * {@code releaseNodeQuarantine} lo reactiva. Solo {@code admin} con TOTP reciente (403 si no); cada acción deja una fila de auditoría.
 * Si el adaptador falla, la transacción se deshace y el estado no cambia (fallo cerrado: un nodo cortado no vuelve por error).
 */
@RestController
class QuarantineController {

    private final NodeStore nodes;
    private final NodeAccess access;
    private final TotpCheck totp;
    private final ProblemFactory problems;
    private final DeviceGateway gateway;
    private final AuditTrail audit;
    private final JdbcClient jdbc;
    private final TransactionTemplate transaction;
    private final ApplicationEventPublisher events;
    private final Clock clock;
    private final NodeDirectory directory;
    private final QuarantineLedger ledger;

    QuarantineController(NodeStore nodes, NodeAccess access, TotpCheck totp, ProblemFactory problems, DeviceGateway gateway,
                         AuditTrail audit, JdbcClient jdbc, TransactionTemplate transaction, ApplicationEventPublisher events,
                         Clock clock, NodeDirectory directory, QuarantineLedger ledger) {
        this.nodes = nodes;
        this.access = access;
        this.totp = totp;
        this.problems = problems;
        this.gateway = gateway;
        this.audit = audit;
        this.jdbc = jdbc;
        this.transaction = transaction;
        this.events = events;
        this.clock = clock;
        this.directory = directory;
        this.ledger = ledger;
    }

    @PostMapping("/api/v1/nodes/{node_id}/quarantine")
    ResponseEntity<?> quarantine(@PathVariable("node_id") UUID nodeId, HttpServletRequest request) {
        return act(nodeId, request, true);
    }

    @PostMapping("/api/v1/nodes/{node_id}/quarantine/release")
    ResponseEntity<?> release(@PathVariable("node_id") UUID nodeId, HttpServletRequest request) {
        return act(nodeId, request, false);
    }

    private ResponseEntity<?> act(UUID nodeId, HttpServletRequest request, boolean cut) {
        Caller caller = access.caller();
        Optional<ResponseEntity<?>> denied = access.requireRole(caller, NodeAccess.ADMIN, request);
        if (denied.isPresent()) {
            return denied.get();
        }
        if (!totp.recent(request)) {
            return problems.response(request, 403, null);
        }
        Integer status = transaction.execute(s -> {
            String state = jdbc.sql("SELECT coalesce(quarantine_state, '') FROM node WHERE node_id = ? FOR UPDATE").param(nodeId)
                    .query(String.class).optional().orElse(null);
            if (state == null) {
                return 404;
            }
            // Un nodo dado de baja tiene el certificado revocado: no admite corte ni reactivación.
            if ((cut ? state.equals("cut") : state.isEmpty()) || directory.retired(nodeId)) {
                return 409;
            }
            UUID space = nodes.find(nodeId).map(NodeStore.Row::spaceId).orElse(null);
            Map<String, Object> detail = new LinkedHashMap<>();
            detail.put("previous_state", state.isEmpty() ? null : state);
            if (cut) {
                jdbc.sql("UPDATE node SET quarantine_state = 'cut', quarantined_at = coalesce(quarantined_at, ?) WHERE node_id = ?")
                        .param(java.time.OffsetDateTime.ofInstant(clock.instant(), java.time.ZoneOffset.UTC)).param(nodeId).update();
                gateway.deactivateCertificate(nodeId);
                events.publishEvent(new NodeQuarantined(nodeId, "cut", clock.instant()));
                ledger.entered(nodeId, "cut", "manual", caller.userId());
            } else {
                jdbc.sql("UPDATE node SET quarantine_state = NULL, quarantined_at = NULL WHERE node_id = ?").param(nodeId).update();
                gateway.activateCertificate(nodeId);
                ledger.left(nodeId, state, "manual", caller.userId());
            }
            audit.user(cut ? "node.quarantine" : "node.release", "node", nodeId, space, caller.userId(), detail);
            return 200;
        });
        if (status == null || status != 200) {
            return problems.response(request, status == null ? 500 : status, null);
        }
        return ResponseEntity.ok(NodeController.view(nodes.find(nodeId).orElseThrow(), caller));
    }
}
