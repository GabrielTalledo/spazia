package pe.edu.pucp.tesis.spazia.booking.internal.suggest;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;
import pe.edu.pucp.tesis.spazia.booking.internal.BookingAccess;
import pe.edu.pucp.tesis.spazia.booking.internal.BookingAccess.Caller;

/** Ruta de sugerencias de cambio de horario, solo para el titular de la reserva (FE-13; lo ajeno responde 404). */
@RestController
class SuggestionController {

    private final SuggestionService service;
    private final BookingAccess access;

    SuggestionController(SuggestionService service, BookingAccess access) {
        this.service = service;
        this.access = access;
    }

    @GetMapping("/api/v1/spaces/{space_id}/reservations/{reservation_id}/reschedule-suggestions")
    Map<String, Object> suggestions(@PathVariable("space_id") UUID spaceId, @PathVariable("reservation_id") UUID reservationId) {
        Caller caller = access.require(spaceId, BookingAccess.ALL);
        SuggestionService.Result result = service.suggest(spaceId, reservationId, caller.userId());
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("items", result.items().stream().map(o -> Map.of("starts_at", o.startsAt().toString(),
                "ends_at", o.endsAt().toString(), "expected_severity", o.severity())).toList());
        out.put("current_severity", result.currentSeverity());
        out.put("reason", result.reason());
        return out;
    }
}
