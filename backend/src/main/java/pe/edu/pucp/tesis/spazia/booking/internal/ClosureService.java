package pe.edu.pucp.tesis.spazia.booking.internal;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import pe.edu.pucp.tesis.spazia.audit.AuditTrail;
import pe.edu.pucp.tesis.spazia.booking.ReservationCancelled;
import pe.edu.pucp.tesis.spazia.booking.ClosureScheduled;
import pe.edu.pucp.tesis.spazia.booking.internal.BookingStore.ReservationRow;
import pe.edu.pucp.tesis.spazia.shared.web.FieldIssue;

/**
 * Cierres y mantenimientos del calendario (FE-09, FE-22, INV-04): comparten la franja única con las reservas, así que el {@code EXCLUDE}
 * rechaza un cierre sobre una reserva activa (409, SPEC-001 R7). Con {@code notify_affected} el cierre libera antes las reservas que
 * cruza y publica {@link ClosureScheduled} una sola vez con sus identificadores; el aviso en sí es de F3 (NE-03).
 */
@Service
class ClosureService {

    static final Set<String> REASONS = Set.of("maintenance", "environmental", "administrative");

    /** Cierre listo para la API; {@code affected} solo se informa al crearlo. */
    record View(UUID closureId, Instant startsAt, Instant endsAt, String reason, String description, boolean notifyAffected,
                Integer affected) {
    }

    private final BookingStore store;
    private final JdbcClient jdbc;
    private final TransactionTemplate tx;
    private final AuditTrail audit;
    private final ApplicationEventPublisher events;
    private final Clock clock;

    ClosureService(BookingStore store, JdbcClient jdbc, TransactionTemplate tx, AuditTrail audit, ApplicationEventPublisher events,
                   Clock clock) {
        this.store = store;
        this.jdbc = jdbc;
        this.tx = tx;
        this.audit = audit;
        this.events = events;
        this.clock = clock;
    }

    View create(UUID spaceId, UUID actorId, Instant from, Instant to, String reason, String description, boolean notify) {
        validate(from, to, reason, description);
        return tx.execute(s -> {
            List<ReservationRow> affected = notify ? store.lockConfirmedOverlapping(spaceId, from, to) : List.of();
            for (ReservationRow r : affected) {
                store.markReleased(r.reservationId());
                store.setSlotStatus(spaceId, r.slotId(), "released");
            }
            UUID slotId = UUID.randomUUID();
            if (!store.insertSlot(slotId, spaceId, "closure", from, to)) {
                throw new BookingException(409, "slot_taken", "Ese horario tiene reservas, eventos u otro cierre. "
                        + "Para cerrarlo igualmente, marca que se avise a las personas afectadas.");
            }
            UUID id = UUID.randomUUID();
            jdbc.sql("""
                            INSERT INTO closure (closure_id, space_id, calendar_slot_id, reason, description, notify_affected)
                            VALUES (?, ?, ?, ?, ?, ?)
                            """).param(id).param(spaceId).param(slotId).param(reason).param(description.strip()).param(notify).update();
            List<UUID> ids = affected.stream().map(ReservationRow::reservationId).toList();
            Map<String, Object> detail = new LinkedHashMap<>();
            detail.put("reason", reason);
            detail.put("affected_reservations", ids.size());
            audit.user("closure.create", "closure", id, spaceId, actorId, detail);
            events.publishEvent(new ClosureScheduled(id, spaceId, from, to, reason, notify, ids));
            affected.forEach(r -> events.publishEvent(new ReservationCancelled(UUID.randomUUID(), r.reservationId(), spaceId, r.userId(),
                    r.startsAt(), r.endsAt(), ReservationCancelled.CancelledBy.CLOSURE, reason, clock.instant())));
            return new View(id, from, to, reason, description.strip(), notify, ids.size());
        });
    }

    /** El cierre existe en ese espacio (clave compuesta, como la referencia de {@code notice}). */
    boolean exists(UUID spaceId, UUID closureId) {
        return jdbc.sql("SELECT EXISTS (SELECT 1 FROM closure WHERE space_id = ? AND closure_id = ?)").param(spaceId).param(closureId)
                .query(Boolean.class).single();
    }

    /** Anula el cierre y libera su franja; {@code false} si no existe en el espacio. */
    boolean cancel(UUID spaceId, UUID closureId, UUID actorId) {
        return Boolean.TRUE.equals(tx.execute(s -> {
            UUID slot = jdbc.sql("SELECT calendar_slot_id FROM closure WHERE closure_id = ? AND space_id = ?").param(closureId)
                    .param(spaceId).query(UUID.class).optional().orElse(null);
            if (slot == null) {
                return false;
            }
            store.setSlotStatus(spaceId, slot, "cancelled");
            audit.user("closure.cancel", "closure", closureId, spaceId, actorId, Map.of());
            return true;
        }));
    }

    /** Cierres activos del espacio que se cruzan con el intervalo (AP-12); sin límites, todos los vigentes. */
    List<View> list(UUID spaceId, Instant from, Instant to) {
        return jdbc.sql("""
                        SELECT c.closure_id, lower(cs.slot), upper(cs.slot), c.reason, c.description, c.notify_affected
                          FROM closure c JOIN calendar_slot cs ON cs.space_id = c.space_id AND cs.calendar_slot_id = c.calendar_slot_id
                         WHERE c.space_id = :s AND cs.status = 'active'
                           AND cs.slot && tstzrange(CAST(:a AS timestamptz), CAST(:b AS timestamptz), '[)')
                         ORDER BY lower(cs.slot), c.closure_id
                        """).param("s", spaceId).param("a", BookingStore.utc(from)).param("b", BookingStore.utc(to))
                .query(ClosureService::view).list();
    }

    private static View view(ResultSet rs, int i) throws SQLException {
        return new View(rs.getObject(1, UUID.class), BookingStore.instant(rs, 2), BookingStore.instant(rs, 3), rs.getString(4),
                rs.getString(5), rs.getBoolean(6), null);
    }

    void validate(Instant from, Instant to, String reason, String description) {
        java.util.ArrayList<FieldIssue> issues = new java.util.ArrayList<>();
        if (from == null || to == null || !from.isBefore(to)) {
            issues.add(new FieldIssue("ends_at", "El fin debe ser posterior al inicio."));
        } else if (!to.isAfter(clock.instant())) {
            issues.add(new FieldIssue("ends_at", "El cierre debe terminar en el futuro."));
        }
        if (reason == null || !REASONS.contains(reason)) {
            issues.add(new FieldIssue("reason", "El motivo debe ser maintenance, environmental o administrative."));
        }
        if (description == null || description.isBlank() || description.length() > 500) {
            issues.add(new FieldIssue("description", "Describe el cierre en 1 a 500 caracteres."));
        }
        if (!issues.isEmpty()) {
            throw new BookingException(400, null, null, issues);
        }
    }
}
