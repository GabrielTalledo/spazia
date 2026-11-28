package pe.edu.pucp.tesis.spazia.devices;

import java.time.Duration;
import java.util.UUID;

/** Vista instantánea censurada de un nodo (SPEC-024 §2.1 F, INV-07, INV-14): la imagen no se guarda; se escribe a la respuesta y se descarta. */
public interface InstantView {

    /**
     * Pide y espera una imagen. Lanza {@link SnapshotNotOperationalException} (409), {@link SnapshotQuotaExceededException} (429) o
     * {@link SnapshotTimeoutException} (504).
     */
    Snapshot capture(UUID actorId, UUID spaceId, UUID nodeId, String purpose, String reason, int maxWidthPx);

    record Snapshot(byte[] jpeg, int widthPx) {
    }

    class SnapshotNotOperationalException extends RuntimeException {

        public SnapshotNotOperationalException(String message) {
            super(message);
        }
    }

    class SnapshotQuotaExceededException extends RuntimeException {

        private final Duration retryAfter;

        public SnapshotQuotaExceededException(Duration retryAfter) {
            super("Cuota de vistas instantáneas agotada");
            this.retryAfter = retryAfter;
        }

        public Duration retryAfter() {
            return retryAfter;
        }
    }

    class SnapshotTimeoutException extends RuntimeException {

        public SnapshotTimeoutException(String message) {
            super(message);
        }
    }
}
