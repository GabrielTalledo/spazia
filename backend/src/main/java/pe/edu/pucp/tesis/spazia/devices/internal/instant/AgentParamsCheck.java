package pe.edu.pucp.tesis.spazia.devices.internal.instant;

import java.util.ArrayList;
import java.util.List;
import tools.jackson.databind.JsonNode;

/**
 * Valida el bloque {@code vision} contra el esquema de parámetros que publica la versión del agente (FE-67, SPEC-024 R2): el rango de
 * cada campo es el más estricto entre el contrato y el agente. Los rangos del contrato los aplica el esquema de la configuración; aquí
 * solo se comprueban {@code minimum}, {@code maximum} y {@code enum} del agente. Cada falla lleva el puntero del campo (422).
 */
public final class AgentParamsCheck {

    /** Falla de un campo: puntero JSON y mensaje claro. */
    public record Violation(String pointer, String message) {
    }

    private AgentParamsCheck() {
    }

    public static List<Violation> validate(JsonNode vision, JsonNode agentParamsSchema) {
        List<Violation> out = new ArrayList<>();
        if (vision == null || !vision.isObject() || agentParamsSchema == null || !agentParamsSchema.path("properties").isObject()) {
            return out;
        }
        agentParamsSchema.path("properties").properties().forEach(entry -> {
            JsonNode value = vision.get(entry.getKey());
            if (value == null || value.isNull()) {
                return;
            }
            check("/vision/" + entry.getKey(), value, entry.getValue(), out);
        });
        return out;
    }

    private static void check(String pointer, JsonNode value, JsonNode rule, List<Violation> out) {
        if (value.isNumber()) {
            if (rule.path("minimum").isNumber() && value.asDouble() < rule.path("minimum").asDouble()) {
                out.add(new Violation(pointer, "El valor mínimo que admite esta versión del agente es " + rule.path("minimum").asString() + "."));
            }
            if (rule.path("maximum").isNumber() && value.asDouble() > rule.path("maximum").asDouble()) {
                out.add(new Violation(pointer, "El valor máximo que admite esta versión del agente es " + rule.path("maximum").asString() + "."));
            }
        }
        if (rule.path("enum").isArray()) {
            boolean listed = false;
            for (JsonNode option : rule.path("enum")) {
                listed |= option.equals(value);
            }
            if (!listed) {
                out.add(new Violation(pointer, "Este valor no está entre los que admite esta versión del agente."));
            }
        }
        if (value.isObject() && rule.path("properties").isObject()) {
            rule.path("properties").properties().forEach(e -> {
                JsonNode inner = value.get(e.getKey());
                if (inner != null && !inner.isNull()) {
                    check(pointer + "/" + e.getKey(), inner, e.getValue(), out);
                }
            });
        }
    }
}
