package pe.edu.pucp.tesis.spazia.notification.api;

import java.util.UUID;

/**
 * Canal Telegram (SPEC-026, FE-37): vínculo de una cuenta con un chat mediante un código de un solo uso y envío de texto
 * plano. Detrás del interruptor {@code telegram}; el token del bot se lee de SSM, parámetro
 * {@code /tesis-spazia/prod/telegram/token} (SPEC-026 R17), y nunca sale del adaptador.
 */
public interface TelegramChannel {

    /** Verdadero si el interruptor está encendido y el bot está configurado. */
    boolean available();

    /** Emite un código de vínculo de un solo uso para la persona (vence según {@code spazia.telegram.link-code-ttl}). */
    LinkCode issueLinkCode(UUID appUserId);

    /** Envía un mensaje a la persona si tiene un vínculo activo; devuelve el resultado sin lanzar por fallas del proveedor. */
    SendResult send(UUID appUserId, String text);

    /** Código de vínculo y su vigencia en segundos. */
    record LinkCode(String code, long expiresInSeconds) {
    }

    /** Resultado del envío. */
    enum SendResult { SENT, NOT_LINKED, DISABLED, FAILED }
}
