package pe.edu.pucp.tesis.spazia.booking.internal.series;

import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import pe.edu.pucp.tesis.spazia.booking.ReservationSeriesOccurrenceConflicted;
import pe.edu.pucp.tesis.spazia.booking.internal.BookingStore;
import pe.edu.pucp.tesis.spazia.booking.internal.ReservationService;
import pe.edu.pucp.tesis.spazia.booking.internal.series.SeriesStore.Occurrence;
import pe.edu.pucp.tesis.spazia.booking.internal.series.SeriesStore.Series;
import pe.edu.pucp.tesis.spazia.scheduling.ScheduledTaskHandler;
import pe.edu.pucp.tesis.spazia.scheduling.TaskType;

/**
 * Tarea diaria {@code reservation_series} (R6): materializa las fechas pendientes que entran en la ventana de anticipación, una
 * transacción por fecha. Un choque deja la fecha en {@code conflict} y publica un único aviso; repetir la ejecución no cambia nada.
 */
@Component
class SeriesMaterializationHandler implements ScheduledTaskHandler {

    /** Anticipación máxima que admite la política ({@code max_advance_days ≤ 366}). */
    private static final Duration HORIZON = Duration.ofDays(366);

    private final SeriesStore store;
    private final SeriesService service;
    private final BookingStore bookings;
    private final TransactionTemplate tx;
    private final ApplicationEventPublisher events;
    private final MeterRegistry meters;
    private final Clock clock;

    SeriesMaterializationHandler(SeriesStore store, SeriesService service, BookingStore bookings, TransactionTemplate tx,
                                 ApplicationEventPublisher events, MeterRegistry meters, Clock clock) {
        this.store = store;
        this.service = service;
        this.bookings = bookings;
        this.tx = tx;
        this.events = events;
        this.meters = meters;
        this.clock = clock;
    }

    @Override
    public TaskType type() {
        return TaskType.RESERVATION_SERIES;
    }

    @Override
    public void run(TaskContext context) {
        Instant now = clock.instant();
        for (Occurrence o : store.pending(now.plus(HORIZON))) {
            ReservationService.retrying(() -> tx.execute(s -> store.lockPending(o.seriesId(), o.occursOn())
                    .map(locked -> materialize(locked, now)).orElse(false)));
        }
        store.finish(now);
    }

    private boolean materialize(Occurrence pending, Instant now) {
        Series series = store.find(pending.seriesId()).orElseThrow();
        Instant window = now.plus(Duration.ofDays(bookings.policy(series.spaceId()).maxAdvanceDays()));
        if (!"active".equals(series.status()) || pending.startsAt().isAfter(window)) {
            return false;
        }
        Occurrence done = service.attempt(series.spaceId(), series.userId(), series.rule(), pending, now);
        store.update(done);
        if ("conflict".equals(done.status())) {
            events.publishEvent(new ReservationSeriesOccurrenceConflicted(UUID.randomUUID(), series.seriesId(), series.spaceId(),
                    series.userId(), done.startsAt(), done.endsAt(), now));
            meters.counter("booking.series.conflicts").increment();
        }
        return true;
    }
}
