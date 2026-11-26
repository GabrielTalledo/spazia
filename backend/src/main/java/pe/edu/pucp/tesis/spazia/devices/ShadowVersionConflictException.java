package pe.edu.pucp.tesis.spazia.devices;

/** La versión del Shadow cambió entre la lectura y la escritura: otra publicación se adelantó (AUD-F1-15, concurrencia optimista). */
public class ShadowVersionConflictException extends RuntimeException {

    public ShadowVersionConflictException(String message) {
        super(message);
    }
}
