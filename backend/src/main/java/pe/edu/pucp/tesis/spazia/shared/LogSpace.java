package pe.edu.pucp.tesis.spazia.shared;

import java.util.UUID;
import org.slf4j.MDC;

/**
 * Pone {@code space_id} en el MDC mientras se procesa un mensaje con espacio conocido, para que el registro de la
 * aplicación (lote 06) lo guarde en {@code context} y el operador vea esas filas en {@code GET /app-logs}. Se limpia al cerrar.
 */
public final class LogSpace implements AutoCloseable {

    public static final String KEY = "space_id";
    private final String previous;

    private LogSpace(String previous) {
        this.previous = previous;
    }

    /** Abre el ámbito; con espacio nulo no cambia nada. Usar en try-with-resources. */
    public static LogSpace open(UUID spaceId) {
        String previous = MDC.get(KEY);
        if (spaceId != null) {
            MDC.put(KEY, spaceId.toString());
        }
        return new LogSpace(previous);
    }

    @Override
    public void close() {
        if (previous == null) {
            MDC.remove(KEY);
        } else {
            MDC.put(KEY, previous);
        }
    }
}
