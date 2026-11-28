package pe.edu.pucp.tesis.spazia.integration;

import java.time.Instant;
import java.util.UUID;

/**
 * Evento: un webhook quedó desactivado tras acumular entregas fallidas consecutivas (SPEC-022 R13, D-16). Lo publica el despachador
 * para que los administradores reciban el aviso en la plataforma; no lleva la URL ni el secreto.
 */
public record WebhookDisabled(UUID webhookId, UUID spaceId, int consecutiveFailures, Instant at) {
}
