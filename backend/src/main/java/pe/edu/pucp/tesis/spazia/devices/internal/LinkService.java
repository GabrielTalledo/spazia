package pe.edu.pucp.tesis.spazia.devices.internal;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import pe.edu.pucp.tesis.spazia.devices.NodeStatusChanged;

/**
 * Estado de enlace del nodo (R26, R48, D-05 L585, AP-25): {@code node.link_state} se guarda para emitir una sola transición. El primer
 * latido tras estar fuera de línea (o el primero de todos) lo pasa a {@code online}; el barrido pasa a {@code offline} al nodo cuya
 * última señal tiene más de 660 s. La presencia no lo cambia (es un indicio, 03 L576).
 */
@Component
class LinkService {

    static final Duration SILENCE = Duration.ofSeconds(660);

    private final JdbcClient jdbc;
    private final TransactionTemplate transaction;
    private final ApplicationEventPublisher events;
    private final Clock clock;

    LinkService(JdbcClient jdbc, TransactionTemplate transaction, ApplicationEventPublisher events, Clock clock) {
        this.jdbc = jdbc;
        this.transaction = transaction;
        this.events = events;
        this.clock = clock;
    }

    /** Marca el nodo en línea con la señal recibida en {@code receivedAt} (en la transacción del mensaje); una señal vieja no cuenta. */
    void markOnline(UUID nodeId, UUID spaceId, Instant receivedAt) {
        if (receivedAt.isBefore(clock.instant().minus(SILENCE))) {
            return;
        }
        int rows = jdbc.sql("UPDATE node SET link_state = 'online' WHERE node_id = ? AND link_state IS DISTINCT FROM 'online'")
                .param(nodeId).update();
        if (rows > 0) {
            completeOnboarding(nodeId, receivedAt);
            events.publishEvent(new NodeStatusChanged(nodeId, spaceId, "online", receivedAt));
        }
    }

    /** Primera publicación de un nodo en alta (FE-52, RNF-10): cierra el alta y pasa el nodo de {@code provisioned} a {@code active}. */
    private void completeOnboarding(UUID nodeId, Instant at) {
        OffsetDateTime t = OffsetDateTime.ofInstant(at, ZoneOffset.UTC);
        int done = jdbc.sql("""
                UPDATE node_onboarding SET status = 'completed', step = 'done', first_published_at = :t, finished_at = :t
                WHERE node_id = :node AND status = 'in_progress' AND step = 'first_publish'
                """).param("t", t).param("node", nodeId).update();
        if (done > 0) {
            jdbc.sql("UPDATE node SET status = 'active', updated_at = now() WHERE node_id = ? AND status = 'provisioned'")
                    .param(nodeId).update();
        }
    }

    /** Señal de vida de cualquier mensaje (R48): adelanta {@code last_seen_at} y devuelve el nodo a {@code online}. */
    void touch(UUID nodeId, UUID spaceId, Instant receivedAt) {
        jdbc.sql("UPDATE node SET last_seen_at = GREATEST(COALESCE(last_seen_at, :r), :r) WHERE node_id = :node")
                .param("r", OffsetDateTime.ofInstant(receivedAt, ZoneOffset.UTC)).param("node", nodeId).update();
        markOnline(nodeId, spaceId, receivedAt);
    }

    /** Pasa a {@code offline} los nodos con más de 660 s sin señal y emite una sola vez cada transición; devuelve cuántos. */
    int sweepOffline() {
        Instant now = clock.instant();
        Integer n = transaction.execute(s -> {
            List<UUID> changed = jdbc.sql("""
                            UPDATE node SET link_state = 'offline'
                            WHERE last_seen_at < :limit AND link_state IS DISTINCT FROM 'offline' AND status <> 'retired'
                            RETURNING node_id
                            """)
                    .param("limit", OffsetDateTime.ofInstant(now.minus(SILENCE), ZoneOffset.UTC)).query(UUID.class).list();
            for (UUID id : changed) {
                UUID space = jdbc.sql("SELECT space_id FROM node_assignment WHERE node_id = ? AND valid @> now()").param(id)
                        .query(UUID.class).optional().orElse(null);
                events.publishEvent(new NodeStatusChanged(id, space, "offline", now));
            }
            return changed.size();
        });
        return n == null ? 0 : n;
    }
}
