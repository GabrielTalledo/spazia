package pe.edu.pucp.tesis.spazia.devices;

import java.util.List;

/**
 * Efecto de entregar un mensaje a su manejador (INV-02): filas creadas, reemplazadas o descartadas por duplicadas, el indicador
 * de envío en vivo (R15) y los rechazos parciales por variable (R17).
 */
public record HandlerResult(int created, int replaced, int duplicates, boolean live, List<RejectReason> rejected) {

    public HandlerResult {
        rejected = List.copyOf(rejected);
    }

    public static HandlerResult created(int rows) {
        return new HandlerResult(rows, 0, 0, false, List.of());
    }

    public static HandlerResult duplicate() {
        return new HandlerResult(0, 0, 1, false, List.of());
    }
}
