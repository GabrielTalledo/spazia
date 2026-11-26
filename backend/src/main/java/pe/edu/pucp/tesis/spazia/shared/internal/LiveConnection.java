package pe.edu.pucp.tesis.spazia.shared.internal;

import java.io.IOException;
import java.util.Queue;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicBoolean;
import org.springframework.security.core.Authentication;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import pe.edu.pucp.tesis.spazia.shared.Actor;

/** Un cliente SSE abierto: su emisor, su identidad (INV-05) y el espacio que pidió, si pidió uno. */
final class LiveConnection {

    private final SseEmitter emitter;
    private final Authentication auth;
    private final UUID spaceFilter;
    private final Queue<Runnable> tasks = new ConcurrentLinkedQueue<>();
    private final AtomicBoolean draining = new AtomicBoolean();
    private volatile boolean closed;

    LiveConnection(SseEmitter emitter, Authentication auth, UUID spaceFilter) {
        this.emitter = emitter;
        this.auth = auth;
        this.spaceFilter = spaceFilter;
    }

    Authentication auth() {
        return auth;
    }

    UUID userId() {
        return auth.getPrincipal() instanceof Actor a ? a.userId() : null;
    }

    boolean isAdmin() {
        return auth.getPrincipal() instanceof Actor a && "admin".equals(a.role());
    }

    boolean wants(UUID space) {
        return spaceFilter == null || spaceFilter.equals(space);
    }

    /**
     * Encola un envío de esta conexión: las tareas corren de una en una y en el orden en que se encolaron, así los eventos de una
     * misma conexión salen en el orden de emisión aunque el ejecutor use muchas hebras.
     */
    void enqueue(Executor executor, Runnable task) {
        tasks.add(task);
        drain(executor);
    }

    private void drain(Executor executor) {
        if (tasks.isEmpty() || !draining.compareAndSet(false, true)) {
            return;
        }
        try {
            executor.execute(() -> {
                try {
                    Runnable t;
                    while ((t = tasks.poll()) != null) {
                        try {
                            t.run();
                        } catch (RuntimeException e) {
                            // una tarea fallida no debe frenar las siguientes de la conexión
                        }
                    }
                } finally {
                    draining.set(false);
                    drain(executor);
                }
            });
        } catch (RuntimeException e) {
            draining.set(false);
            throw e;
        }
    }

    /** Envía un evento; si el cliente ya no está, se marca cerrado y devuelve falso. */
    boolean send(SseEmitter.SseEventBuilder event) {
        if (closed) {
            return false;
        }
        try {
            emitter.send(event);
            return true;
        } catch (IOException | IllegalStateException e) {
            closed = true;
            return false;
        }
    }

    void close() {
        closed = true;
        try {
            emitter.complete();
        } catch (RuntimeException e) {
            // ya terminado por el contenedor
        }
    }
}
