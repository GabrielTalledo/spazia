package pe.edu.pucp.tesis.spazia.assistant.internal.actions;

import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.Map;
import java.util.UUID;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import pe.edu.pucp.tesis.spazia.assistant.api.ProposedActionHandler;
import pe.edu.pucp.tesis.spazia.assistant.api.ProposedActionHandler.ActionKind;
import pe.edu.pucp.tesis.spazia.booking.ClosureCommands;
import pe.edu.pucp.tesis.spazia.booking.ReservationCommands;
import pe.edu.pucp.tesis.spazia.booking.ReservationCommands.Refused;
import pe.edu.pucp.tesis.spazia.shared.Actor;
import pe.edu.pucp.tesis.spazia.space.SpaceDirectory;

/**
 * Manejadores de reserva, cancelación y cierre (SPEC-028 §2.2, R12 a R14, FE-203 a FE-205): viven en assistant porque booking no puede
 * depender de assistant sin ciclo; usan los puertos públicos de booking con la identidad y el rol de la sesión de quien confirma.
 */
@Configuration(proxyBeanMethods = false)
class BookingActionHandlers {

    private static final DateTimeFormatter HOUR = DateTimeFormatter.ofPattern("dd/MM HH:mm");

    @Bean
    ProposedActionHandler reservationCreateHandler(ReservationCommands commands, SpaceDirectory spaces) {
        return new Handler(ActionKind.RESERVATION_CREATE) {
            @Override
            Preview check(ActionRequest r, Instant from, Instant to) {
                commands.previewCreate(r.spaceId(), r.actorId(), from, to, 1);
                return new Preview("Reservar", "Se reservará de " + local(spaces, r, from) + " a " + local(spaces, r, to) + ".", 1);
            }

            @Override
            Outcome run(ActionRequest r, Instant from, Instant to) {
                return new Outcome("reservation", commands.create(r.spaceId(), r.actorId(), from, to, 1));
            }
        };
    }

    @Bean
    ProposedActionHandler reservationCancelHandler(ReservationCommands commands, SpaceDirectory spaces) {
        return new Handler(ActionKind.RESERVATION_CANCEL) {
            @Override
            Preview check(ActionRequest r, Instant from, Instant to) {
                ReservationCommands.Target t = commands.previewCancel(r.spaceId(), reservation(r), r.actorId(), role());
                boolean thirdParty = !t.holderId().equals(r.actorId());
                if (thirdParty && !(r.params().get("reason") instanceof String reason && !reason.isBlank())) {
                    throw new ActionRejected("policy_violation", "Para cancelar la reserva de otra persona indica el motivo.");
                }
                return new Preview("Cancelar", "Se liberará la reserva de " + local(spaces, r, t.startsAt()) + " a "
                        + local(spaces, r, t.endsAt()) + (thirdParty ? " y se avisará a la persona." : "."), t.partySize());
            }

            @Override
            Outcome run(ActionRequest r, Instant from, Instant to) {
                check(r, from, to);
                UUID id = reservation(r);
                commands.cancel(r.spaceId(), id, r.actorId(), role(), (String) r.params().get("reason"));
                return new Outcome("reservation", id);
            }
        };
    }

    @Bean
    ProposedActionHandler spaceClosureHandler(ClosureCommands commands, SpaceDirectory spaces) {
        return new Handler(ActionKind.SPACE_CLOSURE) {
            @Override
            Preview check(ActionRequest r, Instant from, Instant to) {
                int affected = commands.previewClosure(r.spaceId(), from, to, reason(r), description(r), notifyAffected(r));
                return new Preview("Cerrar", "El espacio quedará cerrado de " + local(spaces, r, from) + " a " + local(spaces, r, to)
                        + (affected > 0 ? "; se cancelarán " + affected + " reservas y se avisará a esas personas." : "."), affected);
            }

            @Override
            Outcome run(ActionRequest r, Instant from, Instant to) {
                return new Outcome("closure", commands.createClosure(r.spaceId(), r.actorId(), from, to, reason(r), description(r),
                        notifyAffected(r)));
            }
        };
    }

    /** Lee el intervalo canónico y traduce los rechazos de booking a códigos de propuesta. */
    abstract static class Handler implements ProposedActionHandler {
        private final ActionKind kind;

        Handler(ActionKind kind) {
            this.kind = kind;
        }

        abstract Preview check(ActionRequest r, Instant from, Instant to);

        abstract Outcome run(ActionRequest r, Instant from, Instant to);

        @Override
        public ActionKind kind() {
            return kind;
        }

        @Override
        public Preview preview(ActionRequest r) {
            try {
                return check(r, at(r, "starts_at"), at(r, "ends_at"));
            } catch (Refused e) {
                throw rejected(e);
            }
        }

        @Override
        public Outcome execute(ActionRequest r) {
            try {
                return run(r, at(r, "starts_at"), at(r, "ends_at"));
            } catch (Refused e) {
                throw rejected(e);
            }
        }

        private ActionRejected rejected(Refused e) {
            String code = switch (e.refusal()) {
                case SLOT_TAKEN -> kind == ActionKind.SPACE_CLOSURE ? "closure_conflict" : "slot_taken";
                case CANCELLATION_WINDOW -> "cancellation_window_passed";
                case CONFLICT -> "closure_conflict";
                case NOT_FOUND, FORBIDDEN -> "target_not_found";
                case POLICY -> "policy_violation";
            };
            return new ActionRejected(code, code.equals("slot_taken") ? "La franja ya no está libre." : e.getMessage());
        }

        private static Instant at(ActionRequest r, String key) {
            return r.params().get(key) instanceof String s ? Instant.parse(s) : null;
        }
    }

    /** Rol vigente de la sesión que confirma o propone (INV-05); nunca el que traía la propuesta. */
    static String role() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        return auth != null && auth.getPrincipal() instanceof Actor a ? a.role() : "user";
    }

    private static UUID reservation(ProposedActionHandler.ActionRequest r) {
        return UUID.fromString((String) r.params().get("reservation_id"));
    }

    private static String reason(ProposedActionHandler.ActionRequest r) {
        return (String) r.params().get("reason");
    }

    private static boolean notifyAffected(ProposedActionHandler.ActionRequest r) {
        return !Boolean.FALSE.equals(r.params().get("notify_affected"));
    }

    private static String description(ProposedActionHandler.ActionRequest r) {
        if (r.params().get("note") instanceof String note && !note.isBlank()) {
            return note;
        }
        return Map.of("maintenance", "Cierre por mantenimiento", "environmental", "Cierre por condiciones ambientales",
                "administrative", "Cierre administrativo").getOrDefault(reason(r), "Cierre del espacio");
    }

    private static String local(SpaceDirectory spaces, ProposedActionHandler.ActionRequest r, Instant at) {
        return HOUR.withZone(spaces.timezone(r.spaceId())).format(at);
    }
}
