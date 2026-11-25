package pe.edu.pucp.tesis.spazia.shared.internal;

import java.io.IOException;
import java.util.UUID;
import org.springframework.security.core.Authentication;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import pe.edu.pucp.tesis.spazia.shared.Actor;

/** Un cliente SSE abierto: su emisor, su identidad (INV-05) y el espacio que pidió, si pidió uno. */
final class LiveConnection {

    private final SseEmitter emitter;
    private final Authentication auth;
    private final UUID spaceFilter;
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
