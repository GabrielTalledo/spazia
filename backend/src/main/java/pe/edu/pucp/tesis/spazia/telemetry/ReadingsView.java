package pe.edu.pucp.tesis.spazia.telemetry;

import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Lectura de las series de {@code telemetry} para otros módulos (modules.md §2): alertas y recomendaciones consultan el último valor,
 * los minutos recientes y el perfil por hora sin tocar las tablas. Un minuto sin dato (n = 0) no se devuelve: nunca se toma como cero.
 */
public interface ReadingsView {

    record Latest(double value, Instant ts) {
    }

    record Minute(Instant ts, double mean, double min, double max) {
    }

    /** Media por hora local (0 a 23) y días distintos con dato en la ventana; sin dato en una hora, esa hora falta del mapa. */
    record HourlyProfile(Map<Integer, Double> meanByHour, int daysOfData) {
    }

    /** Último valor guardado de la variable en el espacio; vacío si nunca hubo. */
    Optional<Latest> latest(UUID spaceId, String variableCode);

    /** Agregados por minuto con dato en {@code [from, to)}, del más antiguo al más nuevo. */
    List<Minute> minutes(UUID spaceId, String variableCode, Instant from, Instant to);

    /** Perfil por hora local con los agregados horarios desde {@code since} (NE-04). */
    HourlyProfile hourlyProfile(UUID spaceId, String variableCode, ZoneId zone, Instant since);
}
