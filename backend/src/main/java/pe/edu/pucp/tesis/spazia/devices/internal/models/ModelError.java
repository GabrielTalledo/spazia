package pe.edu.pucp.tesis.spazia.devices.internal.models;

/** Rechazo de una operación de modelos con su estado HTTP, un mensaje en español o un código estable del contrato (RFC 9457). */
class ModelError extends RuntimeException {

    final int status;
    final String field;
    final String code;

    ModelError(int status, String field, String message) {
        this(status, field, message, null);
    }

    private ModelError(int status, String field, String message, String code) {
        super(message);
        this.status = status;
        this.field = field;
        this.code = code;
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

    /** 409 con el código del contrato, p. ej. {@code deployment_not_awaiting} (SPEC-027 §2.4). */
    static ModelError conflictCode(String code) {
        return new ModelError(409, null, null, code);
    }
}
