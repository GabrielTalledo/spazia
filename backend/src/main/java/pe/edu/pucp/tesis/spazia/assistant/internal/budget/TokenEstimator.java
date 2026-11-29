package pe.edu.pucp.tesis.spazia.assistant.internal.budget;

import java.util.OptionalInt;
import java.util.function.Supplier;

/**
 * Tokens de entrada de una petición (FE-85, SPEC-019 R11, CAMBIO-008). La estimación cuenta instrucciones, herramientas y mensajes a
 * 3,3 caracteres por token (español y JSON, ESTIMADO); el conteo exacto del proveedor cuesta una llamada, así que solo se pide cuando
 * la pregunta está cerca del tope de entrada o del costo reservado.
 */
public final class TokenEstimator {

    private static final double CHARS_PER_TOKEN = 3.3;
    private static final double NEAR = 0.8;

    private TokenEstimator() {
    }

    public static int estimate(long chars) {
        return (int) Math.ceil(chars / CHARS_PER_TOKEN);
    }

    /** {@code projectedUsd} es lo gastado más el peor caso de la siguiente llamada; {@code exact} solo se invoca cerca del tope. */
    public static int inputTokens(long chars, int limit, double projectedUsd, double capUsd, Supplier<OptionalInt> exact) {
        int estimate = estimate(chars);
        if (estimate < limit * NEAR && projectedUsd < capUsd * NEAR) {
            return estimate;
        }
        return exact.get().orElse(estimate);
    }
}
