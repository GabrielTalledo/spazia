package pe.edu.pucp.tesis.spazia.devices.internal;

import java.util.Map;
import org.springframework.context.ApplicationContext;
import pe.edu.pucp.tesis.spazia.devices.RejectReason;

/** Acceso de pruebas a la ingesta desde subpaquetes del módulo: procesa un mensaje como si llegara de la cola. */
public final class IngestDouble {

    private IngestDouble() {
    }

    /** Procesa el mensaje y devuelve el motivo del rechazo, o nulo si se aceptó. */
    public static RejectReason process(ApplicationContext context, String body) {
        MessageProcessor.Result result = context.getBean(MessageProcessor.class).process(body, Map.of(), null);
        return result.accepted() ? null : result.reason();
    }
}
