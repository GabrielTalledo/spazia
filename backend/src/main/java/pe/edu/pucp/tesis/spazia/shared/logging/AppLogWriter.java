package pe.edu.pucp.tesis.spazia.shared.logging;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import java.sql.Timestamp;
import java.sql.Types;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.SmartLifecycle;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * Escritor asíncrono y por lotes de {@code app_log} (D-18, RNF-20, DLT-020): un hilo propio vacía la cola cada {@code flush-ms} o al llegar
 * al tamaño del lote. Si la base no responde, el lote se escribe en la salida estándar (CloudWatch Logs) y la caída queda registrada; nunca
 * propaga el error a quien registra.
 */
@Component
class AppLogWriter implements SmartLifecycle {

    private static final String INSERT = """
            INSERT INTO app_log (ts, app_log_id, level, module, message, correlation_id, msg_id, traceparent, context)
            VALUES (?, gen_random_uuid(), ?, ?, ?, ?, ?, ?, CAST(? AS jsonb))
            """;

    private final JdbcTemplate jdbc;
    private final JsonMapper mapper;
    private final boolean enabled;
    private final int batchSize;
    private final long flushMs;
    private final BlockingQueue<AppLogRecord> queue;
    private final AppLogAppender appender;
    private volatile boolean running;
    private Thread worker;

    AppLogWriter(JdbcTemplate jdbc, JsonMapper mapper, @Value("${spazia.logging.app-log.enabled:true}") boolean enabled,
                 @Value("${spazia.logging.app-log.batch-size:500}") int batchSize,
                 @Value("${spazia.logging.app-log.flush-ms:1000}") long flushMs,
                 @Value("${spazia.logging.app-log.queue-size:10000}") int queueSize,
                 @Value("${spazia.logging.app-log.min-level:INFO}") String minLevel) {
        this.jdbc = jdbc;
        this.mapper = mapper;
        this.enabled = enabled;
        this.batchSize = batchSize;
        this.flushMs = flushMs;
        this.queue = new ArrayBlockingQueue<>(queueSize);
        this.appender = new AppLogAppender(queue, Level.toLevel(minLevel, Level.INFO));
    }

    @Override
    public void start() {
        if (!enabled || running) {
            return;
        }
        Logger root = (Logger) LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME);
        appender.setContext(root.getLoggerContext());
        appender.start();
        root.addAppender(appender);
        running = true;
        worker = Thread.ofPlatform().name("app-log-writer").daemon(true).start(this::loop);
    }

    @Override
    public void stop() {
        if (!running) {
            return;
        }
        running = false;
        ((Logger) LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME)).detachAppender(appender);
        appender.stop();
        worker.interrupt();
        try {
            worker.join(2000);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        drain(); // lo que quedó en la cola al apagar
    }

    @Override
    public boolean isRunning() {
        return running;
    }

    /** Vacía la cola ahora (pruebas y apagado); devuelve cuántos registros salieron. */
    int drain() {
        int total = 0;
        List<AppLogRecord> batch = new ArrayList<>(batchSize);
        while (queue.drainTo(batch, batchSize) > 0) {
            total += batch.size();
            write(batch);
            batch.clear();
        }
        return total;
    }

    private void loop() {
        List<AppLogRecord> batch = new ArrayList<>(batchSize);
        while (running) {
            try {
                AppLogRecord first = queue.poll(flushMs, TimeUnit.MILLISECONDS);
                if (first == null) {
                    continue;
                }
                batch.add(first);
                queue.drainTo(batch, batchSize - 1);
                write(batch);
                batch.clear();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    private void write(List<AppLogRecord> batch) {
        try {
            jdbc.batchUpdate(INSERT, batch, batch.size(), (ps, r) -> {
                ps.setTimestamp(1, Timestamp.from(r.ts()));
                ps.setString(2, r.level());
                ps.setString(3, r.module());
                ps.setString(4, r.message());
                ps.setObject(5, r.correlationId(), Types.OTHER);
                ps.setObject(6, r.msgId(), Types.OTHER);
                ps.setString(7, r.traceparent());
                ps.setString(8, r.context().isEmpty() ? null : mapper.writeValueAsString(r.context()));
            });
        } catch (RuntimeException e) {
            // Contingencia de D-18: la base no responde; el lote va a la salida estándar y la caída se registra en este mismo canal.
            System.err.println("app_log no disponible (" + e.getClass().getSimpleName() + "): " + batch.size() + " registros a la salida estándar");
            batch.forEach(r -> System.err.println(r.ts() + " " + r.level() + " " + r.module() + " " + r.correlationId() + " " + r.message()));
        }
    }

    long dropped() {
        return appender.dropped();
    }
}
