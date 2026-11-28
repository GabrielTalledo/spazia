package pe.edu.pucp.tesis.spazia.integration.internal;

import java.util.Map;

/**
 * Envío de una entrega a un destino ya validado (SPEC-022 R11, R14, R15). La implementación conecta a la dirección fijada por
 * {@link DestinationGuard}, nunca sigue redirecciones y respeta el plazo configurado; las pruebas la sustituyen por un receptor local.
 */
interface WebhookTransport {

    /** Resultado de un intento: código HTTP (o nulo si no hubo respuesta) y motivo de falla, nulo en un 2xx. */
    record Outcome(Integer status, String error) {
        static Outcome ok(int status) {
            return new Outcome(status, null);
        }

        boolean delivered() {
            return error == null;
        }
    }

    Outcome post(DestinationGuard.Destination destination, Map<String, String> headers, byte[] body);
}
