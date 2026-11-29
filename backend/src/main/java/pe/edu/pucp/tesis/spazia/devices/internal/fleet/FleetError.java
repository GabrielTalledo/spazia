package pe.edu.pucp.tesis.spazia.devices.internal.fleet;

/** Rechazo de una operación de flota con su estado HTTP, el código estable del contrato o el campo con su mensaje (RFC 9457). */
public class FleetError extends RuntimeException {

    final int status;
    final String code;
    final String field;

    FleetError(int status, String code, String field, String message) {
        super(message);
        this.status = status;
        this.code = code;
        this.field = field;
    }

    public static FleetError notFound() {
        return new FleetError(404, null, null, null);
    }

    public static FleetError forbidden() {
        return new FleetError(403, null, null, null);
    }

    /** 409 con el código del contrato, p. ej. {@code node_retired} o {@code rotation_in_progress}. */
    public static FleetError conflict(String code) {
        return new FleetError(409, code, null, null);
    }

    public static FleetError invalid(String field, String message) {
        return new FleetError(400, null, field, message);
    }

    /** Falla de un servicio externo (IoT, aprovisionador): 503 sin detalles internos. */
    public static FleetError unavailable() {
        return new FleetError(503, null, null, null);
    }
}
