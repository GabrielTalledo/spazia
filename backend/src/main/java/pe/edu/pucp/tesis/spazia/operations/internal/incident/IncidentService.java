package pe.edu.pucp.tesis.spazia.operations.internal.incident;

import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import pe.edu.pucp.tesis.spazia.audit.AuditTrail;
import pe.edu.pucp.tesis.spazia.operations.IncidentReported;
import pe.edu.pucp.tesis.spazia.operations.internal.board.BoardException;
import pe.edu.pucp.tesis.spazia.shared.Actor;

/** Reporte y seguimiento de incidencias (FE-20; SPEC-029 R6, R7, R9): reglas, auditoría y evento de aviso. */
@Component
class IncidentService {

    private static final int DAILY_LIMIT = 5;
    private static final ZoneId LIMA = ZoneId.of("America/Lima");
    private static final Map<String, Set<String>> TRANSITIONS = Map.of("open", Set.of("in_progress", "resolved", "dismissed"),
            "in_progress", Set.of("resolved", "dismissed"), "resolved", Set.of(), "dismissed", Set.of());

    private final IncidentStore store;
    private final AuditTrail audit;
    private final ApplicationEventPublisher events;
    private final ObjectProvider<MeterRegistry> meters;
    private final Clock clock;

    IncidentService(IncidentStore store, AuditTrail audit, ApplicationEventPublisher events, ObjectProvider<MeterRegistry> meters,
                    Clock clock) {
        this.store = store;
        this.audit = audit;
        this.events = events;
        this.meters = meters;
        this.clock = clock;
    }

    /** Guarda el reporte; el rol {@code user} tiene un máximo diario por fecha civil de Lima. */
    @Transactional
    public IncidentStore.Incident report(UUID spaceId, Actor reporter, String category, String description) {
        Instant now = clock.instant();
        if ("user".equals(reporter.role())) {
            Instant midnight = LocalDate.ofInstant(now, LIMA).atStartOfDay(LIMA).toInstant();
            if (store.countSince(reporter.userId(), midnight) >= DAILY_LIMIT) {
                throw BoardException.tooMany("Llegaste al máximo de " + DAILY_LIMIT + " reportes por hoy.");
            }
        }
        IncidentStore.Incident incident = new IncidentStore.Incident(UUID.randomUUID(), spaceId, reporter.userId(), category,
                description, "open", null, now, now);
        store.insert(incident);
        audit.user("operations.incident.reported", "incident", incident.id(), spaceId, reporter.userId(), Map.of("category", category));
        events.publishEvent(new IncidentReported(incident.id(), spaceId, category));
        MeterRegistry registry = meters.getIfAvailable();
        if (registry != null) {
            registry.counter("spazia_incidents_total", "category", category).increment();
        }
        return incident;
    }

    /** Cambia el estado según las transiciones válidas; {@code note} sustituye la nota solo si {@code replaceNote}. */
    @Transactional
    public IncidentStore.Incident move(UUID spaceId, UUID id, String status, boolean replaceNote, String note, UUID actorId) {
        IncidentStore.Incident current = store.lock(spaceId, id).orElseThrow(BoardException::notFound);
        if (!TRANSITIONS.get(current.status()).contains(status)) {
            throw BoardException.conflict("incident_transition_invalid", "La incidencia no admite ese cambio de estado.");
        }
        store.update(spaceId, id, status, replaceNote ? note : current.note(), clock.instant());
        audit.user("operations.incident.status_changed", "incident", id, spaceId, actorId,
                Map.of("from", current.status(), "to", status));
        return store.find(spaceId, id).orElseThrow();
    }
}
