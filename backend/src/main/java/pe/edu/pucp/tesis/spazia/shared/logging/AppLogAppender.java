package pe.edu.pucp.tesis.spazia.shared.logging;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.AppenderBase;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Appender de logback que encola los registros de la aplicación sin bloquear al hilo que registra (D-18, RNF-20): solo ofrece a una cola
 * acotada; si está llena descarta y cuenta. Copia {@code correlation_id}, {@code msg_id}, {@code traceparent} y {@code space_id} del MDC.
 */
final class AppLogAppender extends AppenderBase<ILoggingEvent> {

    private static final String BASE_PACKAGE = "pe.edu.pucp.tesis.spazia.";
    private static final String HOP_LOGGER = "spazia.hop";
    private static final Set<String> DEDICATED = Set.of("correlation_id", "msg_id", "traceparent");
    private static final int MAX_MESSAGE = 2000;

    private final BlockingQueue<AppLogRecord> queue;
    private final Level minLevel;
    private final AtomicLong dropped = new AtomicLong();

    AppLogAppender(BlockingQueue<AppLogRecord> queue, Level minLevel) {
        this.queue = queue;
        this.minLevel = minLevel;
        setName("spazia-app-log");
    }

    long dropped() {
        return dropped.get();
    }

    @Override
    protected void append(ILoggingEvent event) {
        String logger = event.getLoggerName();
        // Solo código de Spazia y las marcas por salto: el ruido de JDBC o del pool no debe alimentar su propia escritura.
        if (!event.getLevel().isGreaterOrEqual(minLevel) || !(logger.startsWith(BASE_PACKAGE) || logger.equals(HOP_LOGGER))) {
            return;
        }
        if (logger.startsWith(AppLogWriter.class.getPackageName())) {
            return;
        }
        Map<String, String> mdc = event.getMDCPropertyMap();
        String traceparent = blankToNull(mdc.get("traceparent"));
        UUID correlation = TraceIds.parse(mdc.get("correlation_id"));
        if (correlation == null) {
            correlation = TraceIds.fromTraceparent(traceparent);
        }
        Map<String, String> context = new LinkedHashMap<>();
        mdc.forEach((k, v) -> {
            if (!DEDICATED.contains(k) && v != null) {
                context.put(k, v);
            }
        });
        // El espacio viaja dentro de context (no hay columna: R2 exige space_id no nulo en tablas operativas).
        UUID space = TraceIds.parse(mdc.get("space_id"));
        if (space != null) {
            context.put("space_id", space.toString());
        }
        String message = event.getFormattedMessage();
        if (message != null && message.length() > MAX_MESSAGE) {
            message = message.substring(0, MAX_MESSAGE);
        }
        AppLogRecord record = new AppLogRecord(Instant.ofEpochMilli(event.getTimeStamp()), event.getLevel().levelStr.toLowerCase(),
                moduleOf(logger), message == null ? "" : message, correlation, TraceIds.parse(mdc.get("msg_id")), traceparent,
                TraceIds.parse(mdc.get("space_id")), context);
        if (!queue.offer(record)) {
            dropped.incrementAndGet();
        }
    }

    /** Módulo de origen: primer segmento tras el paquete base; las marcas por salto van como {@code shared}. */
    static String moduleOf(String logger) {
        if (!logger.startsWith(BASE_PACKAGE)) {
            return "shared";
        }
        String rest = logger.substring(BASE_PACKAGE.length());
        int dot = rest.indexOf('.');
        return dot < 0 ? rest : rest.substring(0, dot);
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s;
    }
}
