package pe.edu.pucp.tesis.spazia.booking.internal.events;

import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Component;
import pe.edu.pucp.tesis.spazia.booking.api.EventCapacity;

/** Implementa el puerto {@link EventCapacity} sobre los contadores del evento (FE-31). */
@Component
class EventSeats implements EventCapacity {

    private final EventStore events;

    EventSeats(EventStore events) {
        this.events = events;
    }

    @Override
    public Optional<Seats> seats(UUID spaceId, UUID eventId) {
        return events.find(spaceId, eventId, false).map(e -> new Seats(e.capacity(), e.registered(), e.held()));
    }
}
