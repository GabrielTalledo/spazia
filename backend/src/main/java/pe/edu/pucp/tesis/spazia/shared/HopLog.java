package pe.edu.pucp.tesis.spazia.shared;

import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;

/**
 * Marca por salto de la cadena nodo → navegador (Ecuación 4.1, DLT-020): una línea estructurada por salto con {@code hop},
 * {@code traceparent}, {@code t_ms} y, si existe, {@code version}. Los campos salen como MDC (nivel superior en el formato
 * logstash), de modo que CloudWatch Logs los une por {@code traceparent}. Solo registro: sin datos personales ni secretos.
 */
public final class HopLog {

    public static final String LOGGER = "spazia.hop";
    private static final Logger LOG = LoggerFactory.getLogger(LOGGER);

    private HopLog() {
    }

    /** Emite la marca de un salto; sin {@code traceparent} no hay con qué unirla y no se emite. */
    public static void mark(String hop, String traceparent, long tMs, Long version) {
        if (traceparent == null || traceparent.isBlank()) {
            return;
        }
        MDC.put("hop", hop);
        MDC.put("t_ms", Long.toString(tMs));
        MDC.put("traceparent", traceparent);
        if (version != null) {
            MDC.put("version", Long.toString(version));
        }
        try {
            LOG.info("salto {}", hop);
        } finally {
            MDC.remove("hop");
            MDC.remove("t_ms");
            MDC.remove("version");
            // traceparent lo gobierna quien lo puso (el procesador del mensaje), no este método.
        }
    }

    /** Una sola línea para varios mensajes (envío SSE de una ventana): {@code traceparents} separados por coma. */
    public static void markAll(String hop, List<String> traceparents, long tMs, Long version) {
        if (traceparents.isEmpty()) {
            return;
        }
        MDC.put("hop", hop);
        MDC.put("t_ms", Long.toString(tMs));
        MDC.put("traceparents", String.join(",", traceparents));
        if (version != null) {
            MDC.put("version", Long.toString(version));
        }
        try {
            LOG.info("salto {}", hop);
        } finally {
            MDC.remove("hop");
            MDC.remove("t_ms");
            MDC.remove("version");
            MDC.remove("traceparents");
        }
    }
}
