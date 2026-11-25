package pe.edu.pucp.tesis.spazia.devices;

/** Un mensaje que no debe reintentarse (R14, R47): deshace su transacción y se borra de la cola con su motivo. */
public class RejectedMessageException extends RuntimeException {

    private final RejectReason reason;

    public RejectedMessageException(RejectReason reason, String detail) {
        super(detail);
        this.reason = reason;
    }

    public RejectReason reason() {
        return reason;
    }
}
