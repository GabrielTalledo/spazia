package pe.edu.pucp.tesis.spazia.notification.internal.email;

import java.time.Instant;
import java.util.UUID;

/** Emisión y verificación de tokens firmados de baja de un tipo de correo (SPEC-021 §2.2, ADR-0020, DLT-045). */
public interface UnsubscribeTokens {

    String issue(UUID userId, EmailKind kind, Instant now);

    /**
     * Token determinista para un lote de correo: el mismo destinatario, lote ({@code batchKey}) e instante de emisión dan el mismo
     * token, de modo que un reintento con la misma {@code Idempotency-Key} envía un mensaje idéntico (SPEC-021 R18).
     */
    String issueFor(UUID userId, EmailKind kind, Instant issuedAt, String batchKey);

    /** Lanza {@link MalformedToken} (400), {@link InvalidToken} (401) o {@link UnknownKey} (404). */
    Verified verify(String token, Instant now);

    record Verified(UUID userId, EmailKind kind, String tokenHash, String kid) {
    }

    class MalformedToken extends RuntimeException {
    }

    /** {@code code}: {@code invalid_signature} o {@code token_expired}. */
    class InvalidToken extends RuntimeException {
        private final String code;

        public InvalidToken(String code) {
            this.code = code;
        }

        public String code() {
            return code;
        }
    }

    class UnknownKey extends RuntimeException {
    }
}
