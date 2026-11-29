package pe.edu.pucp.tesis.spazia.operations.internal.board;

import java.net.URI;
import java.util.UUID;

/**
 * Rechazo de dominio del tablero y de las incidencias (SPEC-029): lleva el estado HTTP, el motivo estable del contrato y el mensaje
 * humano. Al lanzarse dentro de una transacción la revierte, así ningún rechazo deja cambios a medias.
 */
public class BoardException extends RuntimeException {

    private final int status;
    private final String code;
    private final String field;
    private final URI location;
    private final UUID existingWorkItemId;
    private long retryAfterSeconds;

    private BoardException(int status, String code, String field, String message, URI location,
                           UUID existingWorkItemId) {
        super(message);
        this.status = status;
        this.code = code;
        this.field = field;
        this.location = location;
        this.existingWorkItemId = existingWorkItemId;
    }

    public static BoardException invalid(String field, String message) {
        return new BoardException(400, null, field, message, null, null);
    }

    public static BoardException notFound() {
        return new BoardException(404, null, null, "No encontrado", null, null);
    }

    public static BoardException conflict(String code, String message) {
        return new BoardException(409, code, null, message, null, null);
    }

    /** 409 que señala la tarea que ya existe: cabecera {@code Location} y propiedad {@code work_item_id} (SPEC-029 R5). */
    public static BoardException alreadyOpen(URI location, UUID workItemId) {
        return new BoardException(409, "work_item_already_open", null, "Ya hay una tarea abierta para este origen.", location,
                workItemId);
    }

    public static BoardException unprocessable(String code, String field, String message) {
        return new BoardException(422, code, field, message, null, null);
    }

    public static BoardException tooMany(String message) {
        return new BoardException(429, "rate_limited", "description", message, null, null);
    }

    /** 429 por ritmo de escritura (DLT-028); la respuesta lleva {@code Retry-After}. */
    static BoardException rateLimited(long retryAfterSeconds) {
        BoardException e = new BoardException(429, "rate_limited", null, "Demasiadas escrituras seguidas.", null, null);
        e.retryAfterSeconds = retryAfterSeconds;
        return e;
    }

    /** Segundos de espera; 0 si el rechazo no es por ritmo. */
    public long retryAfterSeconds() {
        return retryAfterSeconds;
    }

    public int status() {
        return status;
    }

    public String code() {
        return code;
    }

    public String field() {
        return field;
    }

    public URI location() {
        return location;
    }

    /** Tarea ya abierta para el mismo origen; nulo en los demás rechazos. */
    public UUID existingWorkItemId() {
        return existingWorkItemId;
    }
}
