package pe.edu.pucp.tesis.spazia.devices.internal;

import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;
import org.springframework.jdbc.core.simple.JdbcClient;
import software.amazon.awssdk.services.sqs.SqsClient;
import software.amazon.awssdk.services.sqs.model.DeleteMessageBatchRequest;
import software.amazon.awssdk.services.sqs.model.DeleteMessageBatchRequestEntry;
import software.amazon.awssdk.services.sqs.model.Message;
import software.amazon.awssdk.services.sqs.model.MessageSystemAttributeName;
import software.amazon.awssdk.services.sqs.model.ReceiveMessageRequest;

/**
 * Adaptador de la cola de ingesta (NodeMessageSource, ADR-0004 opción A, SPEC-006 R11 y R14): sondeo largo, lotes, visibilidad y
 * borrado solo después de confirmar la transacción (INV-01). Con la base caída el circuito se abre y el bucle deja de recibir.
 */
class SqsNodeMessageSource implements SmartLifecycle {

    private static final Logger LOG = LoggerFactory.getLogger(SqsNodeMessageSource.class);
    private static final long STOP_GRACE_MILLIS = 2000;

    private final SqsClient sqs;
    private final IngestProperties props;
    private final MessageProcessor processor;
    private final CircuitBreaker circuit;
    private final JdbcClient jdbc;
    private final IngestMetrics metrics;
    private final AtomicBoolean running = new AtomicBoolean();
    private final CountDownLatch stopSignal = new CountDownLatch(1);
    private Thread worker;

    SqsNodeMessageSource(SqsClient sqs, IngestProperties props, MessageProcessor processor, CircuitBreaker circuit,
                         JdbcClient jdbc, IngestMetrics metrics) {
        this.sqs = sqs;
        this.props = props;
        this.processor = processor;
        this.circuit = circuit;
        this.jdbc = jdbc;
        this.metrics = metrics;
    }

    @Override
    public void start() {
        if (running.compareAndSet(false, true)) {
            worker = Thread.ofVirtual().name("ingest-sqs").start(this::loop);
        }
    }

    @Override
    public void stop() {
        if (running.compareAndSet(true, false)) {
            stopSignal.countDown();
            try {
                worker.join(STOP_GRACE_MILLIS);
                if (worker.isAlive()) {
                    worker.interrupt();
                    worker.join(STOP_GRACE_MILLIS);
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }

    @Override
    public boolean isRunning() {
        return running.get();
    }

    private void loop() {
        while (running.get()) {
            try {
                cycle();
            } catch (RuntimeException e) {
                LOG.error("Falla inesperada del bucle de ingesta; sigue sondeando", e);
                pause(props.idlePauseMillis());
            }
        }
    }

    /** Un ciclo: con el circuito abierto no se recibe; en semiabierto solo se sondea la base, sin gastar recibos de los mensajes. */
    private void cycle() {
        if (!circuit.tryAcquirePermission()) {
            pause(Math.min(props.idlePauseMillis(), 500));
            return;
        }
        if (circuit.getState() == CircuitBreaker.State.HALF_OPEN) {
            probeDatabase();
            return;
        }
        List<Message> batch;
        try {
            batch = receive();
        } catch (RuntimeException e) {
            if (running.get()) {
                circuit.onError(0, TimeUnit.NANOSECONDS, e);
                LOG.warn("No se pudo leer la cola: {}", e.getMessage());
            }
            return;
        }
        List<Message> confirmed = new ArrayList<>();
        Throwable dependencyFailure = null;
        for (Message message : batch) {
            try {
                processor.process(message.body(), attributes(message), sentTimestamp(message));
                confirmed.add(message);
            } catch (RuntimeException e) {
                if (DependencyFailures.isDependencyFailure(e)) {
                    dependencyFailure = e;
                    break;
                }
                // Error inesperado de este mensaje: no se borra; vuelve al vencer la visibilidad y tras 5 recibos pasa a fallidos.
                metrics.outcome("error");
                LOG.error("Error al procesar el mensaje {}; se reintentará", message.messageId(), e);
            }
        }
        delete(confirmed);
        if (dependencyFailure != null) {
            circuit.onError(0, TimeUnit.NANOSECONDS, dependencyFailure);
            LOG.warn("Dependencia caída; el circuito cuenta la falla: {}", dependencyFailure.getMessage());
        } else {
            circuit.onSuccess(0, TimeUnit.NANOSECONDS);
        }
    }

    private void probeDatabase() {
        try {
            jdbc.sql("SELECT 1").query(Integer.class).single();
            circuit.onSuccess(0, TimeUnit.NANOSECONDS);
        } catch (RuntimeException e) {
            circuit.onError(0, TimeUnit.NANOSECONDS, e);
        }
    }

    private List<Message> receive() {
        return sqs.receiveMessage(ReceiveMessageRequest.builder()
                .queueUrl(props.queueUrl())
                .waitTimeSeconds(props.waitTimeSeconds())
                .maxNumberOfMessages(props.maxMessages())
                .visibilityTimeout(props.visibilityTimeoutSeconds())
                .messageAttributeNames("All")
                .messageSystemAttributeNames(MessageSystemAttributeName.SENT_TIMESTAMP)
                .build()).messages();
    }

    /** Borra en lote solo lo ya confirmado; si el borrado falla, el mensaje vuelve y la idempotencia lo absorbe (INV-02). */
    private void delete(List<Message> confirmed) {
        if (confirmed.isEmpty()) {
            return;
        }
        List<DeleteMessageBatchRequestEntry> entries = new ArrayList<>();
        for (int i = 0; i < confirmed.size(); i++) {
            entries.add(DeleteMessageBatchRequestEntry.builder().id(String.valueOf(i)).receiptHandle(confirmed.get(i).receiptHandle()).build());
        }
        try {
            var response = sqs.deleteMessageBatch(DeleteMessageBatchRequest.builder().queueUrl(props.queueUrl()).entries(entries).build());
            if (response.hasFailed() && !response.failed().isEmpty()) {
                LOG.warn("El borrado de {} mensajes falló; reaparecerán y se descartarán por duplicados", response.failed().size());
            }
        } catch (RuntimeException e) {
            LOG.warn("El borrado en lote falló; los mensajes reaparecerán y se descartarán por duplicados: {}", e.getMessage());
        }
    }

    private static Map<String, String> attributes(Message message) {
        Map<String, String> result = new HashMap<>();
        message.messageAttributes().forEach((name, value) -> {
            if (value.stringValue() != null) {
                result.put(name, value.stringValue());
            }
        });
        return result;
    }

    private static Instant sentTimestamp(Message message) {
        String value = message.attributes().get(MessageSystemAttributeName.SENT_TIMESTAMP);
        return value == null ? null : Instant.ofEpochMilli(Long.parseLong(value));
    }

    private void pause(long millis) {
        try {
            stopSignal.await(millis, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
