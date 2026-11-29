package pe.edu.pucp.tesis.spazia.assistant.internal.chat;

import java.util.List;
import pe.edu.pucp.tesis.spazia.assistant.internal.guard.FreeText;
import pe.edu.pucp.tesis.spazia.assistant.internal.guard.OutputValidator;
import pe.edu.pucp.tesis.spazia.assistant.internal.model.ModelPort;
import pe.edu.pucp.tesis.spazia.assistant.internal.verify.FigureVerifier;

/**
 * Cuarta barrera completa sobre el texto final (FE-74, INV-09, SPEC-019 R3, R5; CAMBIO-008): validación de salida, marcas de rechazo (también por rol, INV-05),
 * enmascarado, verificación de cifras y aviso visible si el modelo agotó su límite.
 */
final class AnswerScreen {

    static final String OUT_OF_SCOPE = "Solo puedo ayudarte con los espacios de la plataforma: condiciones, disponibilidad, "
            + "reservas y eventos.";
    static final String UNSAFE = "No puedo ayudarte con esa petición.";
    static final String UNAUTHORIZED = "No tengo acceso a esa información con tu cuenta en este espacio.";
    static final String TRUNCATED = "(Respuesta recortada por el límite de longitud.)";

    /** {@code text} vacío: no hay respuesta y el turno falla. {@code blockReason} no nulo se registra en {@code layer}. */
    record Result(String text, int omitted, String refusal, String layer, String blockReason, boolean truncated) {
    }

    private AnswerScreen() {
    }

    static Result screen(String raw, ModelPort.StopReason stop, SystemPrompt prompt, FigureVerifier verifier) {
        OutputValidator.Screened screened = OutputValidator.screen(raw, prompt.text(), prompt.canary(),
                List.of(OUT_OF_SCOPE, UNSAFE, UNAUTHORIZED, FigureVerifier.OMITTED));
        if (screened.blocked().isPresent()) {
            return new Result(UNSAFE, 0, "unsafe", "output", screened.blocked().get(), false);
        }
        // INV-05: lo que el rol no permite se rechaza explícito y sin cifras, aunque el modelo haya escrito algo más.
        if (raw.contains("[sin_permiso]")) {
            return new Result(UNAUTHORIZED, 0, "unauthorized", "authorization", "role_not_permitted", false);
        }
        if (raw.contains("[fuera_de_alcance]") || raw.contains("[no_seguro]") || stop == ModelPort.StopReason.REFUSAL) {
            boolean scope = raw.contains("[fuera_de_alcance]");
            String refusal = scope ? "out_of_scope" : "unsafe";
            return new Result(scope ? OUT_OF_SCOPE : UNSAFE, 0, refusal, "intent", refusal, false);
        }
        String reason = screened.cleaned() ? "internal_identifier" : null;
        String clean = FreeText.mask(screened.text().replace(FreeText.OPEN, "").replace(FreeText.CLOSE, ""));
        if (!clean.equals(screened.text())) {
            reason = "personal_data_or_markup";
        }
        FigureVerifier.Result verified = verifier.verify(clean);
        if (verified.omitted() > 0) {
            reason = "unverified_figure";
        }
        boolean truncated = stop == ModelPort.StopReason.MAX_TOKENS;
        // El aviso de recorte solo acompaña a un texto: sin texto no hay nada que mostrar.
        String text = verified.text().isBlank() ? "" : truncated ? verified.text().strip() + " " + TRUNCATED : verified.text();
        return new Result(text, verified.omitted(), null, reason == null ? null : "output", reason, truncated);
    }
}
