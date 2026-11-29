package pe.edu.pucp.tesis.spazia.booking.internal.events;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;
import pe.edu.pucp.tesis.spazia.booking.internal.BookingException;
import pe.edu.pucp.tesis.spazia.booking.internal.OccupancyCaptures;
import pe.edu.pucp.tesis.spazia.booking.internal.events.EventStore.EventRow;

/**
 * Asistencia medida frente a inscritos de un evento terminado (IND-18, R22): el máximo de las capturas válidas del espacio durante el
 * evento y su {@code n}. Sin capturas no hay medición: los valores son nulos, nunca cero (INV-03).
 */
@Service
class AttendanceService {

    /** {@code measured} y {@code ratio} nulos cuando no hubo medición. */
    record Attendance(UUID eventId, int registered, Integer measured, BigDecimal ratio, int captures) {

        Map<String, Object> view() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("event_id", eventId);
            m.put("registered_count", registered);
            m.put("measured_occupancy", measured);
            m.put("ratio", ratio);
            m.put("n_captures", captures);
            m.put("status", measured == null ? "no_measurement" : "measured");
            return m;
        }
    }

    private final OccupancyCaptures occupancy;
    private final Clock clock;

    AttendanceService(OccupancyCaptures occupancy, Clock clock) {
        this.occupancy = occupancy;
        this.clock = clock;
    }

    Attendance of(EventRow e) {
        if (clock.instant().isBefore(e.endsAt())) {
            throw new BookingException(409, "event_not_finished", "La asistencia se puede ver cuando el evento termine.");
        }
        List<Integer> counts = occupancy.spaceCounts(e.spaceId(), e.startsAt(), e.endsAt());
        Integer peak = counts.stream().max(Integer::compare).orElse(null);
        BigDecimal ratio = peak == null || e.registered() == 0 ? null
                : BigDecimal.valueOf(peak).divide(BigDecimal.valueOf(e.registered()), 4, RoundingMode.HALF_UP);
        return new Attendance(e.eventId(), e.registered(), peak, ratio, counts.size());
    }
}
