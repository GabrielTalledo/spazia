package pe.edu.pucp.tesis.spazia.shared.internal;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import java.time.Duration;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import pe.edu.pucp.tesis.spazia.shared.LiveStateSource;
import pe.edu.pucp.tesis.spazia.shared.HopLog;
import pe.edu.pucp.tesis.spazia.shared.LiveStreams;
import pe.edu.pucp.tesis.spazia.shared.SpaceAccessPolicy;
import tools.jackson.databind.json.JsonMapper;

/**
 * Reparte los avisos de {@code spazia_live} a los clientes SSE de esta réplica (03 D-08, SD-03, INV-05): primer evento de un espacio
 * inmediato y los siguientes en ventanas de 1 s; cada cliente recibe solo los espacios que {@link SpaceAccessPolicy} le permite.
 * El latido NOTIFY mantiene vivo el oyente aunque no haya cambios (D-08 L982) y los cierres por usuario o espacio cumplen DLT-028.
 */
@Component
class LiveHub implements LiveStreams, DisposableBean {

    private static final Logger LOG = LoggerFactory.getLogger(LiveHub.class);
    private static final Set<String> READ_ROLES = Set.of("user", "operator", "admin");
    private static final Set<String> STAFF_ROLES = Set.of("operator", "admin");
    private static final int MAX_TRACES = 1_000;
    private static final String HEARTBEAT_NOTIFY = "{\"kind\":\"heartbeat\"}";

    private static final class Window {
        boolean pending;
        long latest;
        final List<String> traces = new ArrayList<>();
    }

    /** Decisión de acceso por (usuario o conexión, espacio): evita una consulta SQL por conexión y evento (TTL corto, INV-05). */
    private record Decision(Object who, UUID space, boolean staffOnly) {
    }

    private final Cache<Decision, Boolean> decisions = Caffeine.newBuilder().expireAfterWrite(Duration.ofSeconds(5)).maximumSize(10_000)
            .build();
    private final LiveProperties props;
    private final JdbcClient jdbc;
    private final ObjectProvider<SpaceAccessPolicy> policy;
    private final ObjectProvider<LiveStateSource> source;
    private final JsonMapper mapper;
    private final Set<LiveConnection> connections = ConcurrentHashMap.newKeySet();
    private final Map<UUID, Window> windows = new HashMap<>();
    private final ScheduledExecutorService scheduler = Executors.newScheduledThreadPool(1, r -> {
        Thread t = new Thread(r, "spazia-live-timer");
        t.setDaemon(true);
        return t;
    });
    private final ExecutorService sender = Executors.newVirtualThreadPerTaskExecutor();

    LiveHub(LiveProperties props, JdbcClient jdbc, ObjectProvider<SpaceAccessPolicy> policy,
            ObjectProvider<LiveStateSource> source, JsonMapper mapper) {
        this.props = props;
        this.jdbc = jdbc;
        this.policy = policy;
        this.source = source;
        this.mapper = mapper;
        scheduler.scheduleAtFixedRate(() -> sendToAll(heartbeatEvent()), props.sseHeartbeatSeconds(), props.sseHeartbeatSeconds(),
                TimeUnit.SECONDS);
        if (props.notifyHeartbeatSeconds() > 0) {
            scheduler.scheduleAtFixedRate(this::notifyHeartbeat, 1, props.notifyHeartbeatSeconds(), TimeUnit.SECONDS);
        }
    }

    /** Abre un flujo: envía {@code retry} aleatorio de 2000 a 5000 ms y, con {@code Last-Event-ID}, repone los estados más nuevos. */
    SseEmitter open(Authentication auth, UUID spaceFilter, Long lastEventId) {
        SseEmitter emitter = new SseEmitter(0L);
        LiveConnection c = new LiveConnection(emitter, auth, spaceFilter);
        connections.add(c);
        emitter.onCompletion(() -> connections.remove(c));
        emitter.onTimeout(emitter::complete);
        emitter.onError(e -> connections.remove(c));
        c.send(SseEmitter.event().reconnectTime(ThreadLocalRandom.current().nextLong(2000, 5001)));
        if (lastEventId != null) {
            c.enqueue(sender, () -> replay(c, lastEventId));
        }
        return emitter;
    }

    /** Aviso de cambio de estado de un espacio, ya con la versión de la fila (D-08 L982). */
    void onStateChanged(UUID space, long version) {
        onStateChanged(space, version, null);
    }

    /**
     * Con la marca {@code traceparent} que viaja en el propio NOTIFY (DLT-020): el salto {@code sse_send} se une por ella en la réplica
     * que entrega, sin depender de la memoria de la réplica que procesó el mensaje.
     */
    void onStateChanged(UUID space, long version, String traceparent) {
        boolean first;
        List<String> traces = new ArrayList<>();
        synchronized (windows) {
            Window w = windows.get(space);
            first = w == null;
            if (first) {
                windows.put(space, new Window());
                if (traceparent != null) {
                    traces.add(traceparent);
                }
            } else {
                w.pending = true;
                w.latest = Math.max(w.latest, version);
                if (traceparent != null && w.traces.size() < MAX_TRACES) {
                    w.traces.add(traceparent);
                }
            }
        }
        if (first) {
            fire(space, version, traces);
            scheduler.schedule(() -> closeWindow(space), props.windowMillis(), TimeUnit.MILLISECONDS);
        }
    }

    /** Estado de una orden del nodo (evento {@code command}); sin ventana de unión: cada transición se entrega (D-08 L982). */
    void onCommand(UUID space, String data) {
        for (LiveConnection c : connections) {
            if (c.wants(space)) {
                c.enqueue(sender, () -> {
                    if (allowed(c, space)) {
                        c.send(SseEmitter.event().name("command").data(data));
                    }
                });
            }
        }
    }

    /** Cambio de una alerta (evento {@code alert}, D-08): solo lo reciben operador y admin con alcance sobre el espacio. */
    void onAlert(UUID space, String data) {
        for (LiveConnection c : connections) {
            if (c.wants(space)) {
                c.enqueue(sender, () -> {
                    if (allowed(c, space, true)) {
                        c.send(SseEmitter.event().name("alert").data(data));
                    }
                });
            }
        }
    }

    private void closeWindow(UUID space) {
        long version = -1;
        List<String> traces = List.of();
        synchronized (windows) {
            Window w = windows.get(space);
            if (w != null && w.pending) {
                w.pending = false;
                version = w.latest;
                traces = List.copyOf(w.traces);
                w.traces.clear();
            } else {
                windows.remove(space);
            }
        }
        if (version >= 0) {
            fire(space, version, traces);
            scheduler.schedule(() -> closeWindow(space), props.windowMillis(), TimeUnit.MILLISECONDS);
        }
    }

    /** Avisa a los clientes que deben reconsultar: el oyente perdió avisos (D-08 L982). */
    void resync() {
        sendToAll(SseEmitter.event().name("resync").data("{}"));
    }

    /**
     * Encola el aviso en cada conexión interesada desde la hebra que lo emite, de modo que cada conexión lo entrega en el orden de
     * emisión; el estado vigente se lee una sola vez, al primer envío, y se comparte entre las conexiones.
     */
    private void fire(UUID space, long version, List<String> traces) {
        Supplier<String> data = memo(() -> stateData(space, version));
        for (LiveConnection c : connections) {
            if (c.wants(space)) {
                c.enqueue(sender, () -> {
                    deliver(c, space, version, data.get());
                    if (!traces.isEmpty()) {
                        HopLog.markAll("sse_send", traces, System.currentTimeMillis(), version);
                    }
                });
            }
        }
    }

    private static Supplier<String> memo(Supplier<String> source) {
        return new Supplier<>() {
            private String value;

            @Override
            public synchronized String get() {
                if (value == null) {
                    value = source.get();
                }
                return value;
            }
        };
    }

    private void deliver(LiveConnection c, UUID space, long version, String data) {
        if (allowed(c, space)) {
            c.send(SseEmitter.event().id(Long.toString(version)).name("state").data(data));
        }
    }

    private void replay(LiveConnection c, long after) {
        record Row(UUID space, long version) {
        }
        List<Row> rows = jdbc.sql("SELECT space_id, max(updated_at) FROM space_state GROUP BY space_id")
                .query((rs, i) -> {
                    Instant at = rs.getObject(2, java.time.OffsetDateTime.class).toInstant();
                    return new Row(rs.getObject(1, UUID.class), at.getEpochSecond() * 1_000_000L + at.getNano() / 1_000L);
                }).list();
        rows.stream().filter(r -> r.version() > after && c.wants(r.space())).sorted(java.util.Comparator.comparingLong(Row::version))
                .forEach(r -> deliver(c, r.space(), r.version(), stateData(r.space(), r.version())));
    }

    private String stateData(UUID space, long version) {
        Map<String, Object> state = new java.util.LinkedHashMap<>();
        state.put("space_id", space);
        state.put("version", version);
        LiveStateSource src = source.getIfAvailable();
        if (src != null) {
            try {
                src.current(space).ifPresent(state::putAll);
            } catch (RuntimeException e) {
                LOG.warn("No se pudo leer el estado vigente del espacio {}", space, e);
            }
        }
        return mapper.writeValueAsString(state);
    }

    private boolean allowed(LiveConnection c, UUID space) {
        return allowed(c, space, false);
    }

    private boolean allowed(LiveConnection c, UUID space, boolean staffOnly) {
        return decisions.get(new Decision(c.userId() != null ? c.userId() : c, space, staffOnly), k -> evaluate(c, space, staffOnly));
    }

    private boolean evaluate(LiveConnection c, UUID space, boolean staffOnly) {
        SpaceAccessPolicy p = policy.getIfAvailable();
        if (p == null) {
            return false;
        }
        SecurityContext ctx = SecurityContextHolder.createEmptyContext();
        ctx.setAuthentication(c.auth());
        SecurityContextHolder.setContext(ctx);
        try {
            return p.check(space, staffOnly ? STAFF_ROLES : READ_ROLES) == SpaceAccessPolicy.Decision.ALLOWED;
        } catch (RuntimeException e) {
            LOG.warn("Falló la autorización del flujo para el espacio {}", space, e);
            return false;
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    private SseEmitter.SseEventBuilder heartbeatEvent() {
        return SseEmitter.event().name("heartbeat").data("{\"ts\":\"" + Instant.now() + "\"}");
    }

    private void sendToAll(SseEmitter.SseEventBuilder event) {
        for (LiveConnection c : connections) {
            c.enqueue(sender, () -> {
                if (!c.send(event)) {
                    connections.remove(c);
                }
            });
        }
    }

    private void notifyHeartbeat() {
        try {
            jdbc.sql("SELECT pg_notify('spazia_live', :payload)").param("payload", HEARTBEAT_NOTIFY).query().singleRow();
        } catch (RuntimeException e) {
            LOG.warn("No se pudo enviar el latido de spazia_live", e);
        }
    }

    @Override
    public void closeUser(UUID userId) {
        decisions.asMap().keySet().removeIf(k -> userId.equals(k.who()));
        for (LiveConnection c : connections) {
            if (userId.equals(c.userId())) {
                connections.remove(c);
                c.close();
            }
        }
    }

    @Override
    public void closeSpace(UUID spaceId) {
        decisions.asMap().keySet().removeIf(k -> spaceId.equals(k.space()));
        for (LiveConnection c : connections) {
            if (!c.isAdmin() && c.wants(spaceId) && !allowed(c, spaceId)) {
                connections.remove(c);
                c.close();
            }
        }
    }

    @Override
    public void destroy() {
        scheduler.shutdownNow();
        connections.forEach(LiveConnection::close);
        connections.clear();
        sender.shutdownNow();
    }
}
