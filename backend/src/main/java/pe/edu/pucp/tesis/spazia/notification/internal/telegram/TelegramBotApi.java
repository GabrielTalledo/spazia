package pe.edu.pucp.tesis.spazia.notification.internal.telegram;

import java.util.List;
import java.util.Optional;

/**
 * Salida hacia la API de bots de Telegram (FE-37, ADR-0027). Ningún error expone la dirección de la petición, porque lleva el token
 * (SPEC-026 R17).
 */
interface TelegramBotApi {

    /** Verdadero si hay un nombre de parámetro configurado para leer el token. */
    boolean configured();

    /** Nombre de usuario del bot; vacío si no está configurado o no se pudo consultar. */
    Optional<String> username();

    /** Mensajes recibidos a partir de {@code offset}. */
    List<Update> updates(long offset);

    /** Falso si el proveedor no aceptó el mensaje. */
    boolean send(long chatId, String text);

    /** Novedad del sondeo; {@code chatId} nulo si no es un mensaje de un chat privado. */
    record Update(long id, Long chatId, String text) {
    }

    /** Falla del proveedor o del token, con un mensaje sin datos sensibles. */
    final class Failure extends RuntimeException {
        Failure(String message) {
            super(message);
        }
    }
}
