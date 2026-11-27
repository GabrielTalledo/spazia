package pe.edu.pucp.tesis.spazia.devices.internal;

import jakarta.servlet.http.HttpServletRequest;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;
import pe.edu.pucp.tesis.spazia.audit.AuditTrail;
import pe.edu.pucp.tesis.spazia.devices.internal.NodeAccess.Caller;
import pe.edu.pucp.tesis.spazia.shared.web.ProblemFactory;

/**
 * Reenvío manual de una orden con el mismo {@code command_id} (SD-04, DLT-016, INV-08): {@code resendSpaceNodeCommand} para
 * operador y administrador y {@code resendNodeCommand} para el administrador, también sin asignar (DLT-036). Tras 3 reenvíos o
 * vencida responde 409; el nodo no ejecuta dos veces la misma orden porque guarda los identificadores atendidos.
 */
@RestController
class CommandResendController {

    private final CommandService commands;
    private final NodeStore nodes;
    private final NodeAccess access;
    private final ProblemFactory problems;
    private final AuditTrail audit;
    private final TransactionTemplate transaction;

    CommandResendController(CommandService commands, NodeStore nodes, NodeAccess access, ProblemFactory problems, AuditTrail audit,
                            TransactionTemplate transaction) {
        this.commands = commands;
        this.nodes = nodes;
        this.access = access;
        this.problems = problems;
        this.audit = audit;
        this.transaction = transaction;
    }

    @PostMapping("/api/v1/spaces/{space_id}/nodes/{node_id}/commands/{command_id}/resend")
    ResponseEntity<?> resendInSpace(@PathVariable("space_id") UUID spaceId, @PathVariable("node_id") UUID nodeId,
                                    @PathVariable("command_id") UUID commandId, HttpServletRequest request) {
        Caller caller = access.caller();
        Optional<ResponseEntity<?>> denied = access.requireRole(caller, NodeAccess.STAFF, request);
        if (denied.isEmpty()) {
            denied = access.checkSpace(spaceId, NodeAccess.STAFF, request);
        }
        if (denied.isPresent()) {
            return denied.get();
        }
        Optional<NodeStore.Row> node = nodes.find(nodeId).filter(n -> spaceId.equals(n.spaceId()));
        return node.isEmpty() ? problems.response(request, 404, null) : resend(node.get(), commandId, caller, request);
    }

    @PostMapping("/api/v1/nodes/{node_id}/commands/{command_id}/resend")
    ResponseEntity<?> resendAny(@PathVariable("node_id") UUID nodeId, @PathVariable("command_id") UUID commandId,
                                HttpServletRequest request) {
        Caller caller = access.caller();
        Optional<ResponseEntity<?>> denied = access.requireRole(caller, NodeAccess.ADMIN, request);
        if (denied.isPresent()) {
            return denied.get();
        }
        Optional<NodeStore.Row> node = nodes.find(nodeId);
        return node.isEmpty() ? problems.response(request, 404, null) : resend(node.get(), commandId, caller, request);
    }

    private ResponseEntity<?> resend(NodeStore.Row node, UUID commandId, Caller caller, HttpServletRequest request) {
        if (commands.find(commandId).filter(c -> c.nodeId().equals(node.nodeId())).isEmpty()) {
            return problems.response(request, 404, null);
        }
        Optional<CommandStore.Row> sent = commands.resend(commandId);
        if (sent.isEmpty()) {
            return problems.response(request, 409, null);
        }
        transaction.executeWithoutResult(s -> audit.user("command.resend", "command", commandId, node.spaceId(), caller.userId(),
                Map.of("node_id", node.nodeId().toString(), "attempts", sent.get().attempts())));
        return ResponseEntity.accepted().body(CommandController.view(sent.get()));
    }
}
