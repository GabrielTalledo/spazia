package pe.edu.pucp.tesis.spazia.reporting.internal.indicators;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Predicate;

/**
 * Datos de un día civil de un espacio con los que se calculan los indicadores diarios (RF-15). Solo contiene lo medido o
 * registrado: un minuto sin dato no está en los mapas, así nunca se confunde con cero (INV-03).
 *
 * @param start inicio del día en la zona del espacio
 * @param end fin del día (exclusivo)
 * @param until fin de lo transcurrido: {@code end} para días cerrados, el minuto actual para hoy
 * @param active si un minuto cae en el horario activo (si el espacio no declara horario, todo el día)
 * @param envVariables variables ambientales habilitadas (IND-22)
 * @param env medias y máximos por minuto con dato, por código de variable
 * @param occupancy personas por minuto (suma de zonas) y si alguna zona estaba en nivel alto
 * @param ingestAgesS segundos entre la marca del minuto y su escritura (sin relojes desfasados)
 * @param nodeAssigned si el espacio tuvo un nodo asignado ese día (IND-24)
 */
public record DayInputs(LocalDate day, ZoneId zone, Instant start, Instant end, Instant until, Predicate<Instant> active, int capacity,
                        int envVariables, Map<String, Map<Instant, Minute>> env, Map<Instant, Occupancy> occupancy,
                        List<Reservation> reservations, List<Closure> closures, List<Alert> alertsOpened, List<Alert> alertsClosed,
                        List<Double> ingestAgesS, boolean nodeAssigned, List<Heartbeat> heartbeats) {

    public record Minute(double mean, double max) {
    }

    public record Occupancy(double total, boolean high) {
    }

    public record Reservation(UUID userId, String status, Instant start, Instant end) {

        public boolean cancelled() {
            return "cancelled".equals(status);
        }
    }

    public record Closure(Instant start, Instant end) {
    }

    public record Alert(Instant opened, Instant acknowledged, Instant closed) {
    }

    public record Heartbeat(Instant ts, double socTempC, Double validCaptureRatio) {
    }
}
