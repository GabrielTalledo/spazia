package pe.edu.pucp.tesis.spazia.assistant.internal.admin;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Consumo del asistente en CSV (FE-116, SPEC-020 R9): los mismos metadatos del listado, con encabezados y valores en español, sin
 * identificadores y sin que una hoja de cálculo pueda ejecutar el contenido de una celda.
 */
final class AiCallsCsv {

    private static final DateTimeFormatter WHEN =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").withZone(ZoneId.of("America/Lima"));
    private static final List<String> HEADER = List.of("Fecha y hora (Lima)", "Función", "Espacio", "Rol", "Estado", "Pasos",
            "Consultas", "Tokens de entrada", "Tokens de salida", "Tokens leídos de caché", "Costo (USD)", "Latencia (ms)",
            "Capa de bloqueo", "Cifras omitidas");
    private static final Map<String, String> STATUS = Map.of("reserved", "En curso", "answered", "Respondida",
            "refused", "Rechazada", "failed", "Con falla", "released", "Liberada");
    private static final Map<String, String> LAYER =
            Map.of("prefilter", "Filtro previo", "intent", "Intención", "authorization", "Permisos", "output", "Salida");

    private AiCallsCsv() {
    }

    /** Filas tal como las entrega {@link AiUsageStore#calls}; un dato ausente queda como celda vacía, nunca como cero. */
    static String write(List<Map<String, Object>> rows) {
        StringBuilder out = new StringBuilder(line(HEADER.stream()));
        for (Map<String, Object> r : rows) {
            out.append(line(Stream.of(
                    WHEN.format((Instant) r.get("created_at")),
                    label(AiUsageStore.FEATURE_LABELS, r.get("feature"), "Otra función"),
                    r.get("space_name"),
                    label(AiUsageStore.ROLE_LABELS, r.get("role"), "Automático"),
                    label(STATUS, r.get("status"), "Sin dato"),
                    r.get("steps"),
                    r.get("tool_calls"),
                    r.get("input_tokens"),
                    r.get("output_tokens"),
                    r.get("cache_read_tokens"),
                    r.get("cost_usd") instanceof BigDecimal cost ? cost.toPlainString() : null,
                    r.get("latency_ms"),
                    label(LAYER, r.get("block_layer"), ""),
                    r.get("omitted_figures"))));
        }
        return out.toString();
    }

    private static String label(Map<String, String> labels, Object code, String otherwise) {
        return code == null ? otherwise : labels.getOrDefault(code.toString(), otherwise);
    }

    private static String line(Stream<?> cells) {
        return cells.map(AiCallsCsv::cell).collect(Collectors.joining(",", "", "\r\n"));
    }

    /** El apóstrofo inicial impide que =, +, -, @, tabulador o retorno se lean como fórmula; después se aplica el entrecomillado. */
    static String cell(Object value) {
        if (value == null) {
            return "";
        }
        String text = value.toString();
        if (value instanceof String && !text.isEmpty() && "=+-@\t\r".indexOf(text.charAt(0)) >= 0) {
            text = "'" + text;
        }
        boolean quote = text.chars().anyMatch(c -> c == ',' || c == '"' || c == '\n' || c == '\r');
        return quote ? '"' + text.replace("\"", "\"\"") + '"' : text;
    }
}
