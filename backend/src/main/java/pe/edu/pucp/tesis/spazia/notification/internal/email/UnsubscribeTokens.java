package pe.edu.pucp.tesis.spazia.notification.internal.email;

import java.time.Instant;
import java.util.UUID;

/** Emisión y verificación de tokens firmados de baja de un tipo de correo (SPEC-021 §2.2, ADR-0020). */
interface UnsubscribeTokens {

    String issue(UUID userId, EmailKind kind, Instant now);

    /** Lanza {@link MalformedToken} (400), {@link InvalidToken} (401) o {@link UnknownKey} (404). */
    Verified verify(String token, Instant now);

    record Verified(UUID userId, EmailKind kind, String tokenHash) {
    }

    class MalformedToken extends RuntimeException {
    }

    class InvalidToken extends RuntimeException {
    }

    class UnknownKey extends RuntimeException {
    }
}
