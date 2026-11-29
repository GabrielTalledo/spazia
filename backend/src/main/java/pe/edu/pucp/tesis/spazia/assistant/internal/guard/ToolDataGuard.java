package pe.edu.pucp.tesis.spazia.assistant.internal.guard;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Detección de instrucciones dentro de los datos que devuelven las herramientas (inyección indirecta, LLM01; CAMBIO-008): cada texto
 * con un patrón de inyección se reemplaza por un aviso neutro antes de llegar al modelo, y se cuenta para el registro.
 */
public final class ToolDataGuard {

    public static final String WITHHELD = FreeText.OPEN + "[texto omitido]" + FreeText.CLOSE;

    /** Datos limpios y número de textos retenidos. */
    public record Scrubbed(Object data, int withheld) {
    }

    private ToolDataGuard() {
    }

    public static Scrubbed scrub(Object data, Prefilter prefilter) {
        AtomicInteger hits = new AtomicInteger();
        Object clean = walk(data, prefilter, hits);
        return new Scrubbed(clean, hits.get());
    }

    private static Object walk(Object value, Prefilter prefilter, AtomicInteger hits) {
        if (value instanceof Map<?, ?> map) {
            Map<String, Object> out = new LinkedHashMap<>();
            map.forEach((k, v) -> out.put(String.valueOf(k), walk(v, prefilter, hits)));
            return out;
        }
        if (value instanceof List<?> list) {
            return list.stream().map(v -> walk(v, prefilter, hits)).toList();
        }
        if (value instanceof String s && s.length() > 12
                && prefilter.carriesInstructions(s.replace(FreeText.OPEN, " ").replace(FreeText.CLOSE, " "))) {
            hits.incrementAndGet();
            return WITHHELD;
        }
        return value;
    }
}
