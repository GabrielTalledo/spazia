package pe.edu.pucp.tesis.spazia.notification.internal;

import java.util.UUID;

/** Enlaces de los avisos hacia la web (CAMBIO-011): una alerta abre su detalle en la consola de operación, no la bandeja. */
public final class NotificationLinks {

    private NotificationLinks() {
    }

    /** Ruta relativa de la alerta con su espacio; la comparten el correo y Telegram. */
    public static String alertPath(UUID spaceId, UUID alertId) {
        return "/ops/alerts?space=" + spaceId + "&alert=" + alertId;
    }
}
