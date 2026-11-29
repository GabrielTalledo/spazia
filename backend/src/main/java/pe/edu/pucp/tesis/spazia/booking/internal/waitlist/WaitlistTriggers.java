package pe.edu.pucp.tesis.spazia.booking.internal.waitlist;

import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;
import pe.edu.pucp.tesis.spazia.booking.EventRegistrationChanged;
import pe.edu.pucp.tesis.spazia.booking.ReservationCancelled;
import pe.edu.pucp.tesis.spazia.booking.ReservationReleased;
import pe.edu.pucp.tesis.spazia.scheduling.ScheduledTaskHandler;
import pe.edu.pucp.tesis.spazia.scheduling.TaskType;

/**
 * Qué dispara la lista de espera (SPEC-025 §2.3, R9): tras confirmar una cancelación, una liberación o una baja de inscripción se
 * ofrece al instante; la tarea {@code waitlist_offers}, cada minuto, vence ofertas (R10) y cubre lo que el intento inmediato no hizo.
 */
@Component
class WaitlistTriggers implements ScheduledTaskHandler {

    private final WaitlistOffers offers;

    WaitlistTriggers(WaitlistOffers offers) {
        this.offers = offers;
    }

    @Override
    public TaskType type() {
        return TaskType.WAITLIST_OFFERS;
    }

    @Override
    public void run(TaskContext context) {
        offers.sweep();
    }

    @TransactionalEventListener
    void onCancelled(ReservationCancelled e) {
        offers.offerQuietly(e.spaceId());
    }

    @TransactionalEventListener
    void onReleased(ReservationReleased e) {
        offers.offerQuietly(e.spaceId());
    }

    @TransactionalEventListener
    void onRegistration(EventRegistrationChanged e) {
        if (e.change() == EventRegistrationChanged.Change.CANCELLED) {
            offers.offerQuietly(e.spaceId());
        }
    }
}
