package pe.edu.pucp.tesis.spazia.devices.internal.models;

/** Rechazo de una operación de modelos con su estado HTTP y un mensaje en español para la persona (RFC 9457). */
class ModelError extends RuntimeException {

    final int status;
    final String field;

    ModelError(int status, String field, String message) {
        super(message);
        this.status = status;
        this.field = field;
    }

    static ModelError notFound() {
        return new ModelError(404, null, null);
    }

    static ModelError invalid(String field, String message) {
        return new ModelError(400, field, message);
    }

    static ModelError conflict(String field, String message) {
        return new ModelError(409, field, message);
    }
}
