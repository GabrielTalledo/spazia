package pe.edu.pucp.tesis.spazia.booking.internal;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import pe.edu.pucp.tesis.spazia.booking.CurrentCondition;
import pe.edu.pucp.tesis.spazia.booking.ExpectedCondition;
import pe.edu.pucp.tesis.spazia.booking.internal.AvailabilityService.Slot;
import pe.edu.pucp.tesis.spazia.booking.internal.BookingStore.ReservationRow;
import pe.edu.pucp.tesis.spazia.shared.Cursor;
import pe.edu.pucp.tesis.spazia.shared.web.FieldIssue;

/** Cuerpos JSON de las rutas de reservas, con las claves del contrato OpenAPI (snake_case, instantes en UTC) y utilidades de consulta. */
public final class BookingViews {

    private BookingViews() {
    }

    public static Map<String, Object> reservation(ReservationRow r) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("reservation_id", r.reservationId());
        m.put("space_id", r.spaceId());
        m.put("space_name", r.spaceName());
        m.put("status", r.status());
        m.put("starts_at", r.startsAt().toString());
        m.put("ends_at", r.endsAt().toString());
        m.put("party_size", r.partySize());
        m.put("checked_in_at", r.checkedInAt() == null ? null : r.checkedInAt().toString());
        m.put("cancelled_at", r.cancelledAt() == null ? null : r.cancelledAt().toString());
        m.put("series_id", r.seriesId());
        m.put("released_at", r.releasedAt() == null ? null : r.releasedAt().toString());
        m.put("release_reason", "no_show".equals(r.releaseReason()) ? "no_show" : null);
        return m;
    }

    static Map<String, Object> policy(Policy p) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("slot_minutes", p.slotMinutes());
        m.put("min_minutes", p.minMinutes());
        m.put("max_minutes", p.maxMinutes());
        m.put("max_advance_days", p.maxAdvanceDays());
        m.put("max_active_per_user", p.maxActivePerUser());
        m.put("cancel_deadline_minutes", p.cancelDeadlineMinutes());
        m.put("no_show_release_minutes", p.noShowReleaseMinutes());
        m.put("waitlist_enabled", p.waitlistEnabled());
        m.put("max_per_day_per_user", p.maxPerDayPerUser());
        m.put("check_in_required", p.checkInRequired());
        m.put("waitlist_offer_minutes", p.waitlistOfferMinutes());
        return m;
    }

    static Map<String, Object> closure(ClosureService.View c) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("closure_id", c.closureId());
        m.put("starts_at", c.startsAt().toString());
        m.put("ends_at", c.endsAt().toString());
        m.put("reason", c.reason());
        m.put("description", c.description());
        m.put("notify_affected", c.notifyAffected());
        if (c.affected() != null) {
            m.put("affected_reservations", c.affected());
        }
        return m;
    }

    static Map<String, Object> slot(Slot s) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("starts_at", s.startsAt().toString());
        m.put("ends_at", s.endsAt().toString());
        m.put("status", s.status());
        ExpectedCondition e = s.expected();
        if (e == null) {
            m.put("expected_condition", null);
        } else {
            Map<String, Object> c = new LinkedHashMap<>();
            c.put("level", e.level());
            c.put("basis", e.basis());
            c.put("weeks_of_data", e.weeksOfData());
            c.put("variables", e.variables().stream().map(BookingViews::variable).toList());
            m.put("expected_condition", c);
        }
        return m;
    }

    private static Map<String, Object> variable(ExpectedCondition.Variable v) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("variable", v.variable());
        m.put("value", v.value());
        m.put("level", v.level());
        m.put("category", v.category());
        m.put("basis", v.basis());
        return m;
    }

    static Map<String, Object> current(CurrentCondition c) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("variable", c.variable());
        m.put("value", c.value());
        m.put("level", c.level());
        m.put("category", c.category());
        m.put("ts", c.ts() == null ? null : c.ts().toString());
        return m;
    }

    /** Página con cursor opaco {@code (starts_at, id)}; la fila extra pedida a la base indica si hay más. */
    static Map<String, Object> page(List<ReservationRow> rows, int limit) {
        boolean more = rows.size() > limit;
        List<ReservationRow> items = more ? rows.subList(0, limit) : rows;
        List<Map<String, Object>> out = new ArrayList<>();
        items.forEach(r -> out.add(reservation(r)));
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("items", out);
        ReservationRow last = items.isEmpty() ? null : items.get(items.size() - 1);
        m.put("next_cursor", more && last != null ? new Cursor(last.startsAt(), last.reservationId()).encode() : null);
        return m;
    }

    /** Instante ISO 8601 con desfase; nulo si falta, y registra el campo si es inválido. */
    public static Instant instant(String text, String field, List<FieldIssue> issues) {
        if (text == null) {
            return null;
        }
        try {
            return OffsetDateTime.parse(text).toInstant();
        } catch (DateTimeParseException e) {
            issues.add(new FieldIssue(field, "Usa fecha y hora con formato ISO 8601."));
            return null;
        }
    }
}
