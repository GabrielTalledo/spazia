package pe.edu.pucp.tesis.spazia.devices.internal;

import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.transaction.support.TransactionTemplate;
import pe.edu.pucp.tesis.spazia.devices.CommandCompleted;
import pe.edu.pucp.tesis.spazia.devices.DeviceGateway;
import pe.edu.pucp.tesis.spazia.devices.NodeStatusChanged;
import pe.edu.pucp.tesis.spazia.shared.LiveStateNotifier;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Ciclo de vida de las órdenes a nodos (R25, INV-08, D-07 L909–L918): emisión por MQTT, transiciones con acuses que nunca retroceden,
 * reenvío hasta 3 veces con el mismo {@code command_id}, vencimiento y aviso del estado. Un acuse tras un estado final no cambia la
 * orden (queda en {@code node_event}). {@code attempt} del mensaje va de 1 a 4; {@code attempts} de la tabla cuenta reenvíos (0 a 3).
 */
@Component
class CommandService {

    private static final Logger LOG = LoggerFactory.getLogger(CommandService.class);
    private static final int BATCH = 100;
    /** Tope del resultado de diagnóstico (diagnostic-result v1), igual que {@code ck_command_result}. */
    static final int MAX_RESULT_BYTES = 8192;

    private final CommandStore store;
    private final DeviceGateway gateway;
    private final TransactionTemplate transaction;
    private final ApplicationEventPublisher events;
    private final LiveStateNotifier live;
    private final JsonMapper json;
    private final Clock clock;

    CommandService(CommandStore store, DeviceGateway gateway, TransactionTemplate transaction, ApplicationEventPublisher events,
                   LiveStateNotifier live, JsonMapper json, Clock clock) {
        this.store = store;
        this.gateway = gateway;
        this.transaction = transaction;
        this.events = events;
        this.live = live;
        this.json = json;
        this.clock = clock;
    }

    /** Mensaje {@code command.v1} del núcleo al nodo (D-07); {@code attempt} = reenvíos + 1. */
    Map<String, Object> message(UUID id, String type, Instant issuedAt, Instant expiresAt, int attempt, JsonNode params) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("v", 1);
        m.put("command_id", id.toString());
        m.put("type", type);
        m.put("issued_at", issuedAt.toString());
        m.put("expires_at", expiresAt.toString());
        m.put("attempt", attempt);
        m.put("params", params);
        return m;
    }

    /** Guarda la orden y la publica; si la publicación falla queda {@code created} y el barrido la reintenta antes de vencer. */
    CommandStore.Row issue(UUID nodeId, UUID spaceId, String type, JsonNode params, UUID origin) {
        return issue(nodeId, spaceId, type, params, "user", origin);
    }

    /** Como {@link #issue(UUID, UUID, String, JsonNode, UUID)} con el origen explícito: {@code user}, {@code task} o {@code system}. */
    CommandStore.Row issue(UUID nodeId, UUID spaceId, String type, JsonNode params, String originKind, UUID origin) {
        return issue(nodeId, spaceId, type, params, originKind, origin, null);
    }

    /** Como el anterior, ligada a una sesión de mantenimiento (ADR-0025) si {@code sessionId} no es nulo. */
    CommandStore.Row issue(UUID nodeId, UUID spaceId, String type, JsonNode params, String originKind, UUID origin, UUID sessionId) {
        return issue(nodeId, spaceId, type, params, originKind, origin, sessionId, null);
    }

    /**
     * Como el anterior; {@code onInsert} corre en la transacción que guarda la orden y antes de publicarla (SPEC-030 R12): si falla,
     * la orden no se guarda ni sale al nodo.
     */
    CommandStore.Row issue(UUID nodeId, UUID spaceId, String type, JsonNode params, String originKind, UUID origin, UUID sessionId,
                           java.util.function.Consumer<UUID> onInsert) {
        Instant now = clock.instant().truncatedTo(java.time.temporal.ChronoUnit.MILLIS);
        String commandClass = CommandRules.classOf(type);
        Instant expires = now.plus(CommandRules.validity(commandClass));
        UUID id = UuidV7.next(now.toEpochMilli());
        transaction.executeWithoutResult(s -> {
            store.insert(id, nodeId, spaceId, type, commandClass, params, originKind, origin, now, expires, sessionId);
            if (onInsert != null) {
                onInsert.accept(id);
            }
        });
        send(store.find(id).orElseThrow(), false);
        return store.find(id).orElseThrow();
    }

    /** Publica la orden (QoS 1) y registra el envío; {@code resend} suma un reenvío. Devuelve si salió. */
    boolean send(CommandStore.Row c, boolean resend) {
        Instant now = clock.instant();
        if (!now.isBefore(c.expiresAt())) {
            return false;
        }
        int attempt = c.attempts() + (resend ? 1 : 0) + 1;
        try {
            gateway.publishCommand(c.nodeId(), json.writeValueAsString(message(c.commandId(), c.kind(), c.createdAt(), c.expiresAt(), attempt, c.params())));
        } catch (RuntimeException e) {
            LOG.warn("No se pudo publicar la orden {}: {}", c.commandId(), e.toString());
            return false;
        }
        Boolean marked = transaction.execute(s -> {
            boolean ok = store.markSent(c.commandId(), now, resend);
            if (ok) {
                announce(store.find(c.commandId()).orElseThrow());
            }
            return ok;
        });
        return Boolean.TRUE.equals(marked);
    }

    /** Efecto de un acuse del nodo sobre la orden; si ya está en estado final o el salto es inválido, se ignora. */
    void onAck(UUID nodeId, UUID commandId, String state, String code, String detail, Instant receivedAt) {
        onAck(nodeId, commandId, state, code, detail, null, receivedAt);
    }

    /**
     * Como el anterior, con el {@code result} opcional del acuse (ack v1, SPEC-030 R11): se guarda solo si la orden es un diagnóstico
     * de sesión del mismo tipo que pasó a {@code succeeded} y el resultado mide 8 KiB o menos; si no, se descarta.
     */
    void onAck(UUID nodeId, UUID commandId, String state, String code, String detail, JsonNode result, Instant receivedAt) {
        transaction.executeWithoutResult(s -> {
            Optional<CommandStore.Row> c = store.find(commandId).filter(r -> r.nodeId().equals(nodeId));
            if (c.isPresent() && store.transition(commandId, state, receivedAt, code, detail)) {
                if ("succeeded".equals(state) && acceptable(c.get(), result)) {
                    store.saveResult(commandId, result);
                }
                completed(store.find(commandId).orElseThrow(), receivedAt);
            }
        });
    }

    private static boolean acceptable(CommandStore.Row c, JsonNode result) {
        return result != null && result.isObject() && "diagnostic".equals(c.commandClass())
                && c.kind().equals(result.path("type").asString(""))
                && result.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8).length <= MAX_RESULT_BYTES;
    }

    /** Vence las órdenes cuyo plazo pasó (cada 5 s, seguro con dos réplicas) y devuelve cuántas. */
    int expireDue() {
        Instant now = clock.instant();
        Integer n = transaction.execute(s -> {
            List<CommandStore.Row> due = store.lockExpired(now, BATCH);
            for (CommandStore.Row c : due) {
                if (store.transition(c.commandId(), "expired", now, "expired", null)) {
                    completed(store.find(c.commandId()).orElseThrow(), now);
                }
            }
            return due.size();
        });
        return n == null ? 0 : n;
    }

    /**
     * Vence, en la transacción en curso, las órdenes de la sesión que el nodo aún no recibió (ADR-0025): cerrar o vencer la sesión
     * no deja órdenes en cola para la reconexión. Devuelve cuántas venció.
     */
    int expireSession(UUID sessionId, String code) {
        Instant now = clock.instant();
        int n = 0;
        for (CommandStore.Row c : store.lockPendingBySession(sessionId)) {
            if (store.transition(c.commandId(), "expired", now, code, null)) {
                completed(store.find(c.commandId()).orElseThrow(), now);
                n++;
            }
        }
        return n;
    }

    /** Reenvía las órdenes vigentes sin {@code received} cuya espera (5, 15, 30 s) se cumplió; devuelve cuántas salieron. */
    int resendDue() {
        return resendWhere(null, false);
    }

    private int resendWhere(UUID nodeId, boolean ignoreWait) {
        Instant now = clock.instant();
        List<CommandStore.Row> rows = transaction.execute(s -> store.lockResendable(now, nodeId, ignoreWait, BATCH));
        int sent = 0;
        for (CommandStore.Row c : rows == null ? List.<CommandStore.Row>of() : rows) {
            if (send(c, "sent".equals(c.state()))) {
                sent++;
            }
        }
        return sent;
    }

    /**
     * Reenvío manual con el mismo {@code command_id} (SD-04, DLT-016): solo mientras la orden sigue vigente, sin acuse
     * {@code received} y con menos de 3 reenvíos. Devuelve la orden actualizada o vacío si ya no puede reenviarse (409).
     */
    Optional<CommandStore.Row> resend(UUID commandId) {
        CommandStore.Row c = store.find(commandId).orElse(null);
        boolean open = c != null && ("created".equals(c.state()) || "sent".equals(c.state()));
        if (!open || c.attempts() >= 3 || !send(c, "sent".equals(c.state()))) {
            return Optional.empty();
        }
        return store.find(commandId);
    }

    /** Al volver el nodo a {@code online}, las órdenes vigentes que no llegaron se reenvían sin esperar (D-07). */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    void onStatus(NodeStatusChanged e) {
        if ("online".equals(e.state())) {
            resendWhere(e.nodeId(), true);
        }
    }

    private void completed(CommandStore.Row c, Instant at) {
        announce(c);
        if (CommandStore.FINAL.contains(c.state())) {
            events.publishEvent(new CommandCompleted(c.commandId(), c.nodeId(), c.spaceId(), c.state(), at));
        }
    }

    private void announce(CommandStore.Row c) {
        if (c.spaceId() != null) {
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("command_id", c.commandId());
            data.put("node_id", c.nodeId());
            data.put("type", c.kind());
            data.put("state", c.state());
            data.put("result_code", c.resultCode());
            live.commandChanged(c.spaceId(), json.writeValueAsString(data));
        }
    }

    List<CommandStore.Row> list(UUID nodeId, String state, pe.edu.pucp.tesis.spazia.shared.Cursor before, int limit) {
        return store.list(nodeId, state, before, limit);
    }

    Optional<CommandStore.Row> find(UUID id) {
        return store.find(id);
    }
}
