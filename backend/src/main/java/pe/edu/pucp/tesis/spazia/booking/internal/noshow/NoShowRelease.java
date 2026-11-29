package pe.edu.pucp.tesis.spazia.booking.internal.noshow;

import static pe.edu.pucp.tesis.spazia.booking.internal.BookingStore.instant;
import static pe.edu.pucp.tesis.spazia.booking.internal.BookingStore.utc;

import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import pe.edu.pucp.tesis.spazia.audit.AuditTrail;
import pe.edu.pucp.tesis.spazia.booking.ReservationReleased;
import pe.edu.pucp.tesis.spazia.booking.internal.BookingStore;
import pe.edu.pucp.tesis.spazia.booking.internal.BookingStore.ReservationRow;
import pe.edu.pucp.tesis.spazia.booking.internal.OccupancyCaptures;
import pe.edu.pucp.tesis.spazia.booking.internal.Policy;
import pe.edu.pucp.tesis.spazia.booking.internal.ReservationService;
import pe.edu.pucp.tesis.spazia.scheduling.ScheduledTaskHandler;
import pe.edu.pucp.tesis.spazia.scheduling.TaskType;

/**
 * Tarea {@code no_show_release}, cada 5 minutos (FE-06, R14–R16, RS-08). Pasado el margen desde el inicio, libera la reserva en curso
 * sin asistencia registrada si la política la exige o si la ocupación medida fue casi nula; sin medición no libera (INV-03). No
 * sanciona: la reserva liberada deja de contar en las cuotas. En una reserva hecha ya empezada la franja, el margen corre desde que se
 * creó (DPR-091).
 */
@Component
class NoShowRelease implements ScheduledTaskHandler {

    private record Candidate(UUID reservationId, UUID spaceId, Instant startsAt, Instant createdAt) {
    }

    private final JdbcClient jdbc;
    private final BookingStore store;
    private final OccupancyCaptures occupancy;
    private final TransactionTemplate tx;
    private final ApplicationEventPublisher events;
    private final AuditTrail audit;
    private final MeterRegistry meters;
    private final Clock clock;

    NoShowRelease(JdbcClient jdbc, BookingStore store, OccupancyCaptures occupancy, TransactionTemplate tx,
                  ApplicationEventPublisher events, AuditTrail audit, MeterRegistry meters, Clock clock) {
        this.jdbc = jdbc;
        this.store = store;
        this.occupancy = occupancy;
        this.tx = tx;
        this.events = events;
        this.audit = audit;
        this.meters = meters;
        this.clock = clock;
    }

    @Override
    public TaskType type() {
        return TaskType.NO_SHOW_RELEASE;
    }

    @Override
    public void run(TaskContext context) {
        Instant now = clock.instant();
        for (Candidate c : candidates(now)) {
            Policy policy = store.policy(c.spaceId());
            // El margen corre desde max(inicio, creación): la reserva tardía no se libera al crearse (DPR-091).
            Instant base = c.startsAt().isAfter(c.createdAt()) ? c.startsAt() : c.createdAt();
            Instant deadline = base.plus(Duration.ofMinutes(policy.noShowReleaseMinutes()));
            if (!now.isBefore(deadline) && (policy.checkInRequired() || nearlyEmpty(c.spaceId(), base, deadline))) {
                release(c, now);
            }
        }
    }

    /** Reservas confirmadas, en curso y sin asistencia registrada (ix_reservation_no_show). */
    private List<Candidate> candidates(Instant now) {
        return jdbc.sql("""
                        SELECT reservation_id, space_id, starts_at, created_at FROM reservation
                         WHERE status = 'confirmed' AND checked_in_at IS NULL AND starts_at <= :now AND ends_at > :now
                         ORDER BY starts_at, reservation_id
                        """).param("now", utc(now))
                .query((rs, i) -> new Candidate(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), instant(rs, 3), instant(rs, 4)))
                .list();
    }

    /** Mediana de menos de una persona con al menos dos capturas válidas en el margen [SUPUESTO de SPEC-025, CFL-026]. */
    private boolean nearlyEmpty(UUID spaceId, Instant from, Instant to) {
        List<Integer> counts = occupancy.spaceCounts(spaceId, from, to).stream().sorted().toList();
        int n = counts.size();
        return n >= 2 && counts.get((n - 1) / 2) + counts.get(n / 2) < 2;
    }

    private void release(Candidate c, Instant now) {
        boolean released = ReservationService.retrying(() -> tx.execute(s -> {
            ReservationRow r = store.find(c.spaceId(), c.reservationId(), true).orElse(null);
            if (r == null || !"confirmed".equals(r.status()) || r.checkedInAt() != null) {
                return false;
            }
            store.release(r.reservationId(), "no_show", now);
            store.setSlotStatus(r.spaceId(), r.slotId(), "released");
            events.publishEvent(new ReservationReleased(UUID.randomUUID(), r.reservationId(), r.spaceId(), r.userId(), r.startsAt(),
                    r.endsAt(), ReservationReleased.Reason.NO_SHOW, now));
            Map<String, Object> detail = new LinkedHashMap<>();
            detail.put("reason", "no_show");
            detail.put("starts_at", r.startsAt().toString());
            audit.system("reservation.release", "reservation", r.reservationId(), r.spaceId(), detail);
            return true;
        }));
        if (released) {
            meters.counter("booking.noshow.released").increment();
        }
    }
}
