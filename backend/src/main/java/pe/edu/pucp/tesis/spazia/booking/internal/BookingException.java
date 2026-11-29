package pe.edu.pucp.tesis.spazia.booking.internal;

import java.util.List;
import pe.edu.pucp.tesis.spazia.shared.web.FieldIssue;

/** Rechazo de una regla de reservas con su estado HTTP y su motivo estable ({@code code} del Problem, RFC 9457); deshace la transacción. */
public class BookingException extends RuntimeException {

    private final int status;
    private final String code;
    private final transient List<FieldIssue> errors;

    public BookingException(int status, String code, String message) {
        this(status, code, message, List.of());
    }

    public BookingException(int status, String code, String message, List<FieldIssue> errors) {
        super(message, null, false, false);
        this.status = status;
        this.code = code;
        this.errors = errors;
    }

    public int status() {
        return status;
    }

    public String code() {
        return code;
    }

    public List<FieldIssue> errors() {
        return errors;
    }
}
