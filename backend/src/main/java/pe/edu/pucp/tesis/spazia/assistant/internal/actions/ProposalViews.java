package pe.edu.pucp.tesis.spazia.assistant.internal.actions;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import pe.edu.pucp.tesis.spazia.assistant.api.ProposedActionHandler.ActionKind;
import pe.edu.pucp.tesis.spazia.assistant.api.ProposedActionHandler.Preview;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * Forma pública de una propuesta (esquemas {@code ProposedAction} y {@code ProposedActionSummary}, SPEC-028 §2.1, R22): el resumen y
 * los mensajes los arma el servidor en español, sin identificadores ni códigos internos.
 */
final class ProposalViews {

    static final Map<String, String> FAILURES = Map.of(
            "slot_taken", "La franja ya no está libre.",
            "policy_violation", "La acción no cumple las reglas del espacio.",
            "cancellation_window_passed", "Ya pasó el plazo para cancelar esta reserva.",
            "closure_conflict", "Ese horario tiene un evento u otro cierre.",
            "out_of_scope", "Ya no tienes acceso a este espacio.",
            "role_changed", "Tu rol ya no permite esta acción.",
            "target_not_found", "Lo que se quería cambiar ya no existe.",
            "node_unavailable", "La pantalla del espacio no está disponible.",
            "params_mismatch", "La propuesta cambió desde que se creó; pide una nueva.");

    private static final Map<String, String> DONE = Map.of(
            "notice", "Listo: el aviso quedó creado.",
            "work_item", "Listo: la tarea quedó creada.",
            "display_message", "Listo: el mensaje se envió a la pantalla.",
            "reservation_create", "Listo: tu reserva quedó confirmada.",
            "reservation_cancel", "Listo: la reserva quedó cancelada.",
            "space_closure", "Listo: el cierre quedó programado.");

    private ProposalViews() {
    }

    /** Resumen de la tarjeta a partir de la validación previa y de los parámetros canónicos. */
    static Map<String, Object> summary(ActionKind kind, String spaceName, Map<String, Object> params, Preview preview) {
        Map<String, Object> s = new LinkedHashMap<>();
        s.put("verb", clip(preview.verb(), 40));
        s.put("title", clip(title(kind, params, spaceName), 120));
        s.put("when", params.containsKey("starts_at") ? Map.of("starts_at", params.get("starts_at"), "ends_at", params.get("ends_at"))
                : null);
        s.put("people", preview.affectedPeople() < 0 ? null : preview.affectedPeople());
        s.put("reason", params.get("reason") instanceof String r ? clip(reasonLabel(r), 200) : null);
        List<String> consequences = new ArrayList<>();
        if (preview.consequences() != null) {
            // Un renglón por consecuencia: hasta 4 de 160 caracteres (contrato ProposedActionSummary).
            preview.consequences().lines().filter(l -> !l.isBlank()).limit(4).forEach(l -> consequences.add(clip(l, 160)));
        }
        s.put("consequences", consequences);
        s.put("second_step", kind == ActionKind.RESERVATION_CANCEL || kind == ActionKind.SPACE_CLOSURE);
        return s;
    }

    private static String title(ActionKind kind, Map<String, Object> params, String space) {
        return switch (kind) {
            case RESERVATION_CREATE -> params.get("title") instanceof String t ? t : "Reserva en " + space;
            case RESERVATION_CANCEL -> "Cancelar una reserva en " + space;
            case SPACE_CLOSURE -> "Cierre de " + space;
            case WORK_ITEM -> params.get("title") instanceof String t ? t : "Tarea en " + space;
            case NOTICE -> "Aviso para " + space;
            case DISPLAY_MESSAGE -> "Mensaje en la pantalla de " + space;
        };
    }

    private static String reasonLabel(String reason) {
        return switch (reason) {
            case "maintenance" -> "Mantenimiento";
            case "environmental" -> "Condiciones ambientales";
            case "administrative" -> "Motivo administrativo";
            default -> reason;
        };
    }

    /** Vista {@code ProposedAction}. */
    static Map<String, Object> view(ProposalStore.Row r, String spaceName, JsonMapper mapper) {
        Map<String, Object> v = new LinkedHashMap<>();
        v.put("action_id", r.actionId());
        v.put("kind", r.kind());
        v.put("status", r.status());
        v.put("space", Map.of("space_id", r.spaceId(), "name", spaceName));
        v.put("summary", mapper.readValue(r.summary(), new TypeReference<Map<String, Object>>() {
        }));
        v.put("created_at", r.createdAt().toString());
        v.put("expires_at", r.expiresAt().toString());
        v.put("decided_at", r.decidedAt() == null ? null : r.decidedAt().toString());
        v.put("failure_code", r.failureCode());
        v.put("failure_message", r.failureCode() == null ? null : FAILURES.get(r.failureCode()));
        v.put("result", r.resultRef() == null ? null : Map.of("kind", r.resultKind(), "ref", r.resultRef()));
        return v;
    }

    /** Mensaje del resultado; el mismo para toda confirmación repetida de la misma propuesta. */
    static String message(ProposalStore.Row r) {
        return switch (r.status()) {
            case "confirmed" -> DONE.getOrDefault(r.kind(), "Listo.");
            case "failed" -> FAILURES.getOrDefault(r.failureCode(), "No se pudo completar la acción.");
            case "expired" -> "La propuesta venció; pide una nueva.";
            case "rejected" -> "Descartaste esta propuesta.";
            default -> "La propuesta espera tu confirmación.";
        };
    }

    static String sha256(String text) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String clip(String s, int max) {
        return s == null ? null : s.length() <= max ? s : s.substring(0, max);
    }
}
