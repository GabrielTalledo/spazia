package pe.edu.pucp.tesis.spazia.assistant.internal.actions;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import pe.edu.pucp.tesis.spazia.assistant.api.ProposedActionHandler.ActionKind;
import pe.edu.pucp.tesis.spazia.assistant.internal.model.ModelPort;
import pe.edu.pucp.tesis.spazia.assistant.internal.tools.ToolCatalog;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * Catálogo de T-21 a T-24 (esquemas Tool* del contrato, SPEC-028 §2.1, con el espacio opcional para el modelo porque la plataforma
 * pone el del turno) y su traducción a parámetros canónicos: claves ordenadas y horas en UTC, para que {@code params_hash} detecte
 * cualquier cambio entre proponer y confirmar (R16).
 */
@Component
class ActionTools {

    /** Acción traducida: tipo, herramienta y parámetros canónicos. */
    record Plan(ActionKind kind, String toolId, Map<String, Object> params) {
    }

    /** {@code create_closure} de T-21 está en desuso: se desvía a T-24 (DPR-076). */
    static final class Deprecated extends RuntimeException {
        Deprecated() {
            super("use_propose_space_closure", null, false, false);
        }
    }

    private final List<ToolCatalog.Tool> tools;

    ActionTools(JsonMapper mapper) {
        try (InputStream in = new ClassPathResource("assistant/prompts/actions.v1.json").getInputStream()) {
            List<Map<String, Object>> raw = mapper.readValue(in.readAllBytes(), new TypeReference<>() {
            });
            tools = raw.stream().map(ActionTools::tool).toList();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @SuppressWarnings("unchecked")
    private static ToolCatalog.Tool tool(Map<String, Object> t) {
        return new ToolCatalog.Tool((String) t.get("id"), (String) t.get("name"), Set.copyOf((List<String>) t.get("roles")),
                (String) t.get("description"), (Map<String, Object>) t.get("input_schema"));
    }

    Optional<ToolCatalog.Tool> byName(String name) {
        return tools.stream().filter(t -> t.name().equals(name)).findFirst();
    }

    List<ToolCatalog.Tool> forRole(String role) {
        return tools.stream().filter(t -> t.roles().contains(role)).toList();
    }

    List<ModelPort.ToolDefinition> definitions(String role) {
        return forRole(role).stream().map(t -> new ModelPort.ToolDefinition(t.name(), t.description(), t.inputSchema())).toList();
    }

    /** Traduce la entrada ya validada contra el esquema; lanza {@link IllegalArgumentException} si los valores no tienen sentido. */
    @SuppressWarnings("unchecked")
    Plan plan(ToolCatalog.Tool tool, Map<String, Object> in, ZoneId zone) {
        require(!hasNul(in));
        Map<String, Object> p = new TreeMap<>();
        switch (tool.id()) {
            case "T-22" -> {
                LocalDate day = LocalDate.parse((String) in.get("date"));
                Instant from = day.atTime(LocalTime.parse((String) in.get("start_time"))).atZone(zone).toInstant();
                Instant to = day.atTime(LocalTime.parse((String) in.get("end_time"))).atZone(zone).toInstant();
                interval(p, from, to);
                text(p, "title", in.get("title"), 80);
                return new Plan(ActionKind.RESERVATION_CREATE, "T-22", p);
            }
            case "T-23" -> {
                p.put("reservation_id", java.util.UUID.fromString((String) in.get("reservation_id")).toString());
                text(p, "reason", in.get("reason"), 200);
                return new Plan(ActionKind.RESERVATION_CANCEL, "T-23", p);
            }
            case "T-24" -> {
                interval(p, OffsetDateTime.parse((String) in.get("starts_at")).toInstant(),
                        OffsetDateTime.parse((String) in.get("ends_at")).toInstant());
                p.put("reason", in.get("reason"));
                text(p, "note", in.get("note"), 200);
                p.put("notify_affected", !Boolean.FALSE.equals(in.get("notify_affected")));
                return new Plan(ActionKind.SPACE_CLOSURE, "T-24", p);
            }
            case "T-21" -> {
                Map<String, Object> params = in.get("params") instanceof Map<?, ?> m ? (Map<String, Object>) m : Map.of();
                return new Plan(t21Kind((String) in.get("action")), "T-21", canonical(params));
            }
            default -> throw new IllegalArgumentException("invalid_input");
        }
    }

    /**
     * Solo traduce {@code action} → tipo: la forma de {@code params} la valida únicamente el manejador de cada tipo en su validación
     * previa (aviso en notification, tarea en operations, mensaje de pantalla con el puerto de devices), con mensaje para la persona.
     */
    private static ActionKind t21Kind(String action) {
        return switch (action) {
            case "create_closure" -> throw new Deprecated();
            case "create_work_item" -> ActionKind.WORK_ITEM;
            case "create_notice" -> ActionKind.NOTICE;
            case "send_display_message" -> ActionKind.DISPLAY_MESSAGE;
            default -> throw new IllegalArgumentException("invalid_input");
        };
    }

    private static void interval(Map<String, Object> p, Instant from, Instant to) {
        require(from.isBefore(to));
        p.put("starts_at", from.toString());
        p.put("ends_at", to.toString());
    }

    private static void text(Map<String, Object> p, String key, Object value, int max) {
        if (value instanceof String s && !s.isBlank()) {
            require(s.strip().length() <= max);
            p.put(key, s.strip());
        }
    }

    private static void require(boolean ok) {
        if (!ok) {
            throw new IllegalArgumentException("invalid_input");
        }
    }

    /** Copia con las claves ordenadas en todos los niveles, también dentro de las listas (jsonb no conserva el orden de claves). */
    @SuppressWarnings("unchecked")
    static Map<String, Object> canonical(Map<String, Object> in) {
        Map<String, Object> out = new TreeMap<>();
        in.forEach((k, v) -> out.put(k, canonicalValue(v)));
        return out;
    }

    @SuppressWarnings("unchecked")
    private static Object canonicalValue(Object v) {
        if (v instanceof Map<?, ?> m) {
            return canonical((Map<String, Object>) m);
        }
        if (v instanceof List<?> list) {
            return list.stream().map(ActionTools::canonicalValue).toList();
        }
        return v;
    }

    /** jsonb no admite el carácter NUL ({@code \u0000}) en claves ni textos: se rechaza como entrada inválida antes de guardar. */
    static boolean hasNul(Object v) {
        if (v instanceof String s) {
            return s.indexOf('\u0000') >= 0;
        }
        if (v instanceof Map<?, ?> m) {
            return m.entrySet().stream().anyMatch(e -> hasNul(String.valueOf(e.getKey())) || hasNul(e.getValue()));
        }
        return v instanceof List<?> list && list.stream().anyMatch(ActionTools::hasNul);
    }
}
