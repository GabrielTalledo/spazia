package pe.edu.pucp.tesis.spazia.shared;

import java.time.Instant;
import java.util.UUID;

/**
 * Evento: un webhook quedó desactivado tras acumular entregas fallidas consecutivas (SPEC-022 R13, D-16). Lo publica
 * {@code integration} y lo escucha {@code notification}; vive aquí porque ningún módulo depende de {@code integration}. No lleva la
 * URL ni el secreto.
 */
public record WebhookDisabled(UUID webhookId, UUID spaceId, int consecutiveFailures, Instant at) {
}
