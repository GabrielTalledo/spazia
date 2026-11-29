package pe.edu.pucp.tesis.spazia.occupancy.api.query;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Horas pico de ocupación por día de la semana y hora local (T-06), sobre los agregados horarios. La ocupación de cada hora es la
 * del espacio, suma de sus zonas, como en la serie del espacio; luego se promedia entre los días con dato. También expone la ocupación
 * medida por minuto para el registro de asistencia de booking (IND-18, SPEC-025 R14, DPR-088).
 */
@Component("occupancyPublicQuery")
public class OccupancyQuery {

    private final JdbcClient jdbc;

    OccupancyQuery(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public record Peak(int weekday, int hour, double meanOccupancy, long n) {
    }

    public List<Peak> peakHours(UUID spaceId, Instant from, Instant to, ZoneId zone) {
        return jdbc.sql("""
                        SELECT extract(isodow FROM local)::int, extract(hour FROM local)::int, avg(mean)::float8, count(*)
                        FROM (SELECT hour AT TIME ZONE ? AS local, sum(mean) AS mean FROM occupancy_hour
                              WHERE space_id = ? AND hour >= ? AND hour < ? AND mean IS NOT NULL GROUP BY hour) h
                        GROUP BY 1, 2 ORDER BY 3 DESC, 1, 2 LIMIT 5""")
                .param(zone.getId()).param(spaceId).param(Timestamp.from(from)).param(Timestamp.from(to))
                .query((rs, i) -> new Peak(rs.getInt(1), rs.getInt(2), Math.round(rs.getDouble(3) * 10) / 10.0, rs.getLong(4)))
                .list();
    }

    /**
     * Ocupación del espacio por minuto con captura válida ({@code count IS NOT NULL}, INV-03) en {@code [from, to]}, en orden temporal:
     * dentro del minuto cuenta el máximo de cada zona y luego se suman las zonas. Vacía si no hay medición.
     */
    public List<Integer> spaceCountsPerMinute(UUID spaceId, Instant from, Instant to) {
        return jdbc.sql("""
                        SELECT sum(c)::int FROM (
                            SELECT date_trunc('minute', ts) AS m, max(count) AS c FROM occupancy_count
                             WHERE space_id = ? AND ts >= ? AND ts <= ? AND count IS NOT NULL
                             GROUP BY 1, zone_id) z
                         GROUP BY m ORDER BY m""")
                .param(spaceId).param(Timestamp.from(from)).param(Timestamp.from(to)).query(Integer.class).list();
    }
}
