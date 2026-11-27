package pe.edu.pucp.tesis.spazia.devices.internal;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/**
 * Mensajes manuales y programados en la pantalla del nodo (FE-117, SD-04, DLT-016): cada emisión es una orden
 * {@code display_message} cuyo {@code ttl_s} es lo que falta hasta {@code ends_at}; el nodo retira el aviso solo al vencer. Un
 * mensaje que empieza ya se emite al crearlo; uno futuro lo emite el barrido de {@link DeviceSweeps} al llegar {@code starts_at}.
 */
@Component
class DisplayMessageService {

    /** Máximo de {@code ttl_s} del catálogo de órdenes ({@code command.v1}); también la duración máxima de un mensaje. */
    static final Duration MAX_DURATION = Duration.ofSeconds(3600);
    private static final int MIN_TTL_S = 5;
    private static final int BATCH = 100;

    private final DisplayMessageStore store;
    private final CommandService commands;
    private final TransactionTemplate transaction;
    private final JsonMapper json;
    private final Clock clock;

    DisplayMessageService(DisplayMessageStore store, CommandService commands, TransactionTemplate transaction, JsonMapper json,
                          Clock clock) {
        this.store = store;
        this.commands = commands;
        this.transaction = transaction;
        this.json = json;
        this.clock = clock;
    }

    /** Guarda el mensaje; si ya debe mostrarse, lo emite. El llamador validó espacio, nodo, texto y ventana. */
    DisplayMessageStore.Row create(UUID spaceId, UUID nodeId, String text, String severity, Instant startsAt, Instant endsAt,
                                   String originKind, UUID originId) {
        Instant now = clock.instant().truncatedTo(ChronoUnit.MILLIS);
        UUID id = UuidV7.next(now.toEpochMilli());
        Instant start = startsAt == null || startsAt.isBefore(now) ? now : startsAt;
        DisplayMessageStore.Row row = new DisplayMessageStore.Row(id, spaceId, nodeId, text, severity, start, endsAt, "scheduled",
                originKind, originId, null, now, null);
        transaction.executeWithoutResult(s -> store.insert(row));
        if (!start.isAfter(now)) {
            emit(row);
        }
        return store.find(id).orElseThrow();
    }

    /** Cancela un mensaje no terminado; si ya se mostraba, envía {@code clear_display}. Vacío si ya terminó o se canceló. */
    java.util.Optional<DisplayMessageStore.Row> cancel(UUID id, UUID actor) {
        Instant now = clock.instant();
        Boolean wasActive = transaction.execute(s -> {
            var locked = store.lock(id).filter(m -> "scheduled".equals(m.status()) || "active".equals(m.status()));
            if (locked.isEmpty()) {
                return null;
            }
            store.cancel(id, now);
            return "active".equals(locked.get().status());
        });
        if (wasActive == null) {
            return java.util.Optional.empty();
        }
        DisplayMessageStore.Row m = store.find(id).orElseThrow();
        if (wasActive) {
            for (UUID node : targets(m)) {
                commands.issue(node, m.spaceId(), "clear_display", json.createObjectNode(), "user", actor);
            }
        }
        return java.util.Optional.of(m);
    }

    /** Barrido de 5 s: emite los programados cuyo inicio llegó y cierra los que vencieron; devuelve cuántos emitió. */
    int sweep() {
        Instant now = clock.instant();
        // Se reclama dentro de la transacción (activo, sin orden aún) y se emite fuera: dos réplicas no emiten el mismo mensaje.
        List<DisplayMessageStore.Row> claimed = transaction.execute(s -> {
            List<DisplayMessageStore.Row> due = store.lockDue(now, BATCH).stream().filter(m -> m.endsAt().isAfter(now)).toList();
            due.forEach(m -> store.markActive(m.id(), null));
            return due;
        });
        List<DisplayMessageStore.Row> toEmit = claimed == null ? List.of() : claimed;
        toEmit.forEach(this::emit);
        transaction.executeWithoutResult(s -> store.finishEnded(now));
        return toEmit.size();
    }

    /** Emite la orden a cada nodo destino y deja el mensaje {@code active} con la última orden. */
    private void emit(DisplayMessageStore.Row m) {
        long ttl = Math.min(Math.max(Duration.between(clock.instant(), m.endsAt()).toSeconds(), MIN_TTL_S), MAX_DURATION.toSeconds());
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("text", m.text());
        params.put("severity", m.severity());
        params.put("ttl_s", ttl);
        UUID last = null;
        for (UUID node : targets(m)) {
            last = commands.issue(node, m.spaceId(), "display_message", json.valueToTree(params), m.originKind(), m.originId()).commandId();
        }
        UUID lastCommand = last;
        transaction.executeWithoutResult(s -> store.markActive(m.id(), lastCommand));
    }

    private List<UUID> targets(DisplayMessageStore.Row m) {
        return m.nodeId() != null ? List.of(m.nodeId()) : store.nodesOf(m.spaceId());
    }

    List<DisplayMessageStore.Row> list(UUID spaceId, pe.edu.pucp.tesis.spazia.shared.Cursor before, int limit) {
        return store.list(spaceId, before, limit);
    }

    java.util.Optional<DisplayMessageStore.Row> find(UUID id) {
        return store.find(id);
    }
}
