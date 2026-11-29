package pe.edu.pucp.tesis.spazia.devices.internal;

/** Límite de escrituras agotado (DLT-028): la ruta responde 429 con {@code Retry-After} en segundos. */
public class WriteRateLimited extends RuntimeException {

    private final int retryAfterSeconds;

    WriteRateLimited(int retryAfterSeconds) {
        super(null, null, false, false);
        this.retryAfterSeconds = retryAfterSeconds;
    }

    public int retryAfterSeconds() {
        return retryAfterSeconds;
    }
}
