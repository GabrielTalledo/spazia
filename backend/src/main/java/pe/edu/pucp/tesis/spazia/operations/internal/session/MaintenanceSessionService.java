package pe.edu.pucp.tesis.spazia.operations.internal.session;

import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import pe.edu.pucp.tesis.spazia.audit.AuditTrail;
import pe.edu.pucp.tesis.spazia.devices.api.MaintenanceCommands;
import pe.edu.pucp.tesis.spazia.devices.api.MaintenanceCommands.Target;
import pe.edu.pucp.tesis.spazia.devices.api.MaintenanceCommands.Type;
import pe.edu.pucp.tesis.spazia.operations.internal.board.BoardException;
import tools.jackson.databind.JsonNode;

/**
 * Sesión de mantenimiento acotada por comandos (FE-62, SPEC-030 R8, R9, R12, ADR-0025, INV-06): una abierta por nodo, vence a los
 * 30 min [SUPUESTO] sin prórroga y admite hasta 30 comandos de la lista cerrada. Apertura, cada comando, cierre y vencimiento dejan
 * una fila en {@code audit_log}; cerrarla o vencerla vence en la misma transacción sus órdenes aún no recibidas. El vencimiento se
 * aplica también al usarla, así una sesión vencida nunca envía nada aunque el barrido aún no haya pasado.
 */
@Component
class MaintenanceSessionService {

    static final String ENTITY = "maintenance_session";
    private static final int SWEEP_BATCH = 100;

    private final MaintenanceSessionStore store;
    private final MaintenanceCommands commands;
    private final AuditTrail audit;
    private final TransactionTemplate tx;
    private final MeterRegistry meters;
    private final Clock clock;
    private final Duration length;

    MaintenanceSessionService(MaintenanceSessionStore store, MaintenanceCommands commands, AuditTrail audit, TransactionTemplate tx,
                              MeterRegistry meters, Clock clock,
                              @Value("${spazia.operations.maintenance-session.minutes:30}") long minutes) {
        this.store = store;
        this.commands = commands;
        this.audit = audit;
        this.tx = tx;
        this.meters = meters;
        this.clock = clock;
        // La base exige 30 min o menos (ck_maintenance_session_expiry); la nube puede acortarla para medir el vencimiento.
        this.length = Duration.ofMinutes(Math.max(1, Math.min(30, minutes)));
    }

    /** Abre la sesión: 404 nodo inexistente, 409 dado de baja, sin espacio o con otra sesión abierta. */
    MaintenanceSessionStore.Row open(UUID actorId, UUID nodeId, String reason) {
        Target node = commands.target(nodeId).orElseThrow(BoardException::notFound);
        if ("retired".equals(node.status())) {
            throw BoardException.conflict("node_retired", "El nodo está dado de baja.");
        }
        if (node.spaceId() == null) {
            throw BoardException.conflict("node_unassigned", "El nodo no está asignado a un espacio.");
        }
        Instant now = clock.instant().truncatedTo(ChronoUnit.MILLIS);
        UUID id = UUID.randomUUID();
        try {
            tx.executeWithoutResult(s -> {
                expireDue(now, nodeId);
                store.insert(id, nodeId, node.spaceId(), actorId, reason, now, now.plus(length));
                audit.user("operations.maintenance_session.opened", ENTITY, id, node.spaceId(), actorId,
                        detail(nodeId, "reason", reason, "opened"));
            });
        } catch (DuplicateKeyException e) {
            throw BoardException.conflict("session_already_open", "Ya hay una sesión de mantenimiento abierta en este nodo.");
        }
        meters.counter("spazia_maintenance_sessions_total", "outcome", "opened").increment();
        return store.find(id).orElseThrow();
    }

    /** Sesión vigente según el reloj: si su plazo pasó, la vence (con auditoría) antes de devolverla. */
    MaintenanceSessionStore.Row current(UUID sessionId) {
        MaintenanceSessionStore.Row row = store.find(sessionId).orElseThrow(BoardException::notFound);
        if ("open".equals(row.state()) && !clock.instant().isBefore(row.expiresAt())) {
            tx.executeWithoutResult(s -> expireDue(clock.instant(), row.nodeId()));
            return store.find(sessionId).orElseThrow();
        }
        return row;
    }

    MaintenanceSessionStore.Row close(UUID actorId, UUID sessionId) {
        MaintenanceSessionStore.Row row = current(sessionId);
        if ("expired".equals(row.state())) {
            throw BoardException.conflict("session_expired", "La sesión ya venció.");
        }
        Instant now = clock.instant();
        Boolean closed = tx.execute(s -> {
            if (!store.close(sessionId, actorId, now)) {
                return false;
            }
            Map<String, Object> d = detail(row.nodeId(), "commands_used", row.commandsUsed(), "closed");
            d.put("commands_cancelled", commands.cancelPending(sessionId));
            audit.user("operations.maintenance_session.closed", ENTITY, sessionId, row.spaceId(), actorId, d);
            return true;
        });
        if (!Boolean.TRUE.equals(closed)) {
            throw BoardException.conflict("session_closed", "La sesión ya está cerrada.");
        }
        meters.counter("spazia_maintenance_sessions_total", "outcome", "closed").increment();
        return store.find(sessionId).orElseThrow();
    }

    /**
     * Envía un comando de la lista cerrada: reserva el cupo y guarda la orden con su auditoría en una sola transacción antes de
     * publicarla (R12). 409 si la sesión no está abierta (también al vencer), 422 al llegar a 30; si el envío se rechaza (400 o 409),
     * devuelve el cupo, audita el rechazo y nada sale al nodo.
     */
    MaintenanceCommands.CommandView run(UUID actorId, UUID sessionId, Type type, JsonNode params) {
        MaintenanceSessionStore.Row row = current(sessionId);
        if (!"open".equals(row.state())) {
            throw BoardException.conflict("session_not_open", "La sesión de mantenimiento no está abierta.");
        }
        Instant now = clock.instant();
        if (!Boolean.TRUE.equals(tx.execute(s -> store.reserve(sessionId, now)))) {
            MaintenanceSessionStore.Row again = current(sessionId);
            if ("open".equals(again.state()) && again.commandsUsed() >= MaintenanceSessionStore.MAX_COMMANDS) {
                throw BoardException.unprocessable("session_command_limit", null, "La sesión ya usó sus 30 comandos.");
            }
            throw BoardException.conflict("session_not_open", "La sesión de mantenimiento no está abierta.");
        }
        UUID commandId;
        try {
            commandId = commands.send(row.nodeId(), type, params, sessionId, row.expiresAt(), actorId, id -> {
                Map<String, Object> detail = detail(row.nodeId(), "type", type.wire(), "sent");
                detail.put("command_id", id.toString());
                audit.user("operations.maintenance_session.command_sent", ENTITY, sessionId, row.spaceId(), actorId, detail);
            });
        } catch (MaintenanceCommands.Rejected e) {
            tx.executeWithoutResult(s -> {
                store.release(sessionId);
                Map<String, Object> detail = detail(row.nodeId(), "type", type.wire(), "rejected");
                detail.put("status", e.status());
                if (e.code() != null) {
                    detail.put("code", e.code());
                }
                audit.user("operations.maintenance_session.command_rejected", ENTITY, sessionId, row.spaceId(), actorId, detail);
            });
            throw translate(e);
        } catch (RuntimeException e) {
            tx.executeWithoutResult(s -> store.release(sessionId));
            throw e;
        }
        meters.counter("spazia_maintenance_commands_total", "type", type.wire(), "state", "sent").increment();
        return commands.list(sessionId).stream().filter(c -> c.commandId().equals(commandId)).findFirst().orElseThrow();
    }

    List<MaintenanceCommands.CommandView> commands(UUID sessionId) {
        store.find(sessionId).orElseThrow(BoardException::notFound);
        return commands.list(sessionId);
    }

    /** Vence las sesiones cuyo plazo pasó (todas o las de un nodo), con una fila de auditoría del sistema por sesión. */
    int expireDue(Instant now, UUID nodeId) {
        int n = 0;
        for (MaintenanceSessionStore.Row r : store.lockDue(now, nodeId, SWEEP_BATCH)) {
            if (store.expire(r.sessionId())) {
                Map<String, Object> d = detail(r.nodeId(), "commands_used", r.commandsUsed(), "expired");
                d.put("commands_cancelled", commands.cancelPending(r.sessionId()));
                audit.system("operations.maintenance_session.expired", ENTITY, r.sessionId(), r.spaceId(), d);
                meters.counter("spazia_maintenance_sessions_total", "outcome", "expired").increment();
                n++;
            }
        }
        return n;
    }

    /** Vence las sesiones del nodo cuyo plazo pasó antes de listarlas. */
    void expireDueFor(UUID nodeId) {
        tx.executeWithoutResult(s -> expireDue(clock.instant(), nodeId));
    }

    /** Barrido de la tarea programada (R12: ≤ 1 min tras el plazo). */
    int sweep() {
        Integer n = tx.execute(s -> expireDue(clock.instant(), null));
        return n == null ? 0 : n;
    }

    private static BoardException translate(MaintenanceCommands.Rejected e) {
        return switch (e.status()) {
            case 404 -> BoardException.notFound();
            case 409 -> BoardException.conflict(e.code(), e.getMessage());
            default -> BoardException.invalid(e.field() == null ? "params" : e.field(), e.getMessage());
        };
    }

    private static Map<String, Object> detail(UUID nodeId, String key, Object value, String outcome) {
        Map<String, Object> d = new LinkedHashMap<>();
        d.put("node_id", nodeId.toString());
        d.put(key, value);
        d.put("outcome", outcome);
        return d;
    }
}
