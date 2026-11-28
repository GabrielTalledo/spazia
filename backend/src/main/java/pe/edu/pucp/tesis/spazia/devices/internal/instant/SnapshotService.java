package pe.edu.pucp.tesis.spazia.devices.internal.instant;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import pe.edu.pucp.tesis.spazia.audit.AuditTrail;
import pe.edu.pucp.tesis.spazia.devices.CountingStatus;
import pe.edu.pucp.tesis.spazia.devices.InstantView;
import pe.edu.pucp.tesis.spazia.devices.SnapshotQuotaHalfReached;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Vista instantánea censurada (FE-103, CP-22, INV-07, SPEC-024 R3 a R10): cuota y conteo operativo bajo candado, orden
 * {@code capture_snapshot} o {@code capture_config_image}, canal efímero de 30 s y auditoría sin imagen. La imagen solo se valida
 * (firma, tamaño y ancho) y se devuelve; nunca se escribe en la base, el disco ni los registros.
 */
@Service
class SnapshotService implements InstantView {

    private static final Logger LOG = LoggerFactory.getLogger(SnapshotService.class);

    private record Pending(UUID requestId, InstantCommands.Issued issued, Instant startedAt) {
    }

    private final JdbcClient jdbc;
    private final TransactionTemplate tx;
    private final SnapshotQuota quota;
    private final CountingStatus status;
    private final InstantCommands commands;
    private final SnapshotChannel channel;
    private final AuditTrail audit;
    private final ApplicationEventPublisher events;
    private final MeterRegistry meters;
    private final JsonMapper json;
    private final Clock clock;
    private final Duration timeout;
    private final int maxBytes;

    SnapshotService(JdbcClient jdbc, TransactionTemplate tx, SnapshotQuota quota, CountingStatus status, InstantCommands commands,
                    SnapshotChannel channel, AuditTrail audit, ApplicationEventPublisher events, MeterRegistry meters, JsonMapper json,
                    Clock clock, @Value("${spazia.devices.snapshot.timeout:30s}") Duration timeout,
                    @Value("${spazia.devices.snapshot.max-bytes:102400}") int maxBytes) {
        this.jdbc = jdbc;
        this.tx = tx;
        this.quota = quota;
        this.status = status;
        this.commands = commands;
        this.channel = channel;
        this.audit = audit;
        this.events = events;
        this.meters = meters;
        this.json = json;
        this.clock = clock;
        this.timeout = timeout;
        this.maxBytes = maxBytes;
    }

    @Override
    public Snapshot capture(UUID actorId, UUID spaceId, UUID nodeId, String purpose, String reason, int maxWidthPx) {
        // Fuera de la transacción: consulta el Shadow y su auditoría no debe deshacerse con el rechazo (R5, R10).
        if (!status.isOperational(nodeId)) {
            count(purpose, "not_operational");
            audit.user("devices.snapshot.requested", "node", nodeId, spaceId, actorId, detail(nodeId, purpose, reason, "not_operational", null));
            throw new SnapshotNotOperationalException("El conteo del nodo no está operativo.");
        }
        Pending p = tx.execute(s -> prepare(actorId, spaceId, nodeId, purpose, reason, maxWidthPx));
        Optional<SnapshotChannel.Reply> reply;
        try {
            reply = channel.exchange(nodeId, p.issued().commandId(), timeout, () -> commands.publish(nodeId, p.issued()));
        } catch (RuntimeException e) {
            LOG.warn("Canal efímero de la vista {} sin respuesta: {}", p.issued().commandId(), e.getClass().getSimpleName());
            close(p, actorId, spaceId, nodeId, purpose, reason, "error", "failed", null, null);
            throw new SnapshotTimeoutException("No se pudo contactar al nodo para la vista instantánea.");
        }
        if (reply.isEmpty()) {
            close(p, actorId, spaceId, nodeId, purpose, reason, "timeout", "expired", null, null);
            throw new SnapshotTimeoutException("El nodo no envió la imagen en " + timeout.toSeconds() + " s.");
        }
        if (reply.get().json()) {
            String error = json.readTree(reply.get().body()).path("error").asString("error");
            String outcome = switch (error) {
                case "not_operational" -> "not_operational";
                case "censor_failed" -> "censor_failed";
                default -> "error";
            };
            close(p, actorId, spaceId, nodeId, purpose, reason, outcome, "failed", null, null);
            throw new SnapshotNotOperationalException("El nodo no pudo producir una imagen censurada.");
        }
        byte[] jpeg = reply.get().body();
        OptionalInt width = JpegInfo.width(jpeg);
        if (jpeg.length > maxBytes || width.isEmpty() || width.getAsInt() > maxWidthPx) {
            close(p, actorId, spaceId, nodeId, purpose, reason, "error", "failed", null, null);
            throw new SnapshotNotOperationalException("La imagen del nodo no cumple los límites de tamaño.");
        }
        close(p, actorId, spaceId, nodeId, purpose, reason, "delivered", "succeeded", jpeg.length, width.getAsInt());
        return new Snapshot(jpeg, width.getAsInt());
    }

    private Pending prepare(UUID actorId, UUID spaceId, UUID nodeId, String purpose, String reason, int maxWidthPx) {
        Instant now = clock.instant();
        quota.lock(actorId, spaceId);
        SnapshotQuota.Usage usage = quota.usage(actorId, spaceId, now);
        Optional<Duration> wait = SnapshotQuota.retryAfter(usage, now);
        if (wait.isPresent()) {
            count(purpose, "quota");
            throw new SnapshotQuotaExceededException(wait.get());
        }
        ObjectNode params = json.createObjectNode().put("max_width_px", maxWidthPx).put("reply_qos", 0);
        String type = "config".equals(purpose) ? InstantCommands.CONFIG_IMAGE : InstantCommands.SNAPSHOT;
        InstantCommands.Issued issued = commands.create(nodeId, spaceId, type, params, "user", actorId);
        UUID requestId = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO snapshot_request (snapshot_request_id, command_id, space_id, node_id, requested_by, purpose, reason, requested_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                """).param(requestId).param(issued.commandId()).param(spaceId).param(nodeId).param(actorId).param(purpose).param(reason)
                .param(now.atOffset(ZoneOffset.UTC)).update();
        for (String window : SnapshotQuota.halfCrossed(usage)) {
            events.publishEvent(new SnapshotQuotaHalfReached(actorId, spaceId, window, now));
        }
        return new Pending(requestId, issued, now);
    }

    private void close(Pending p, UUID actorId, UUID spaceId, UUID nodeId, String purpose, String reason, String outcome,
                       String commandState, Integer bytes, Integer width) {
        tx.executeWithoutResult(s -> {
            jdbc.sql("UPDATE snapshot_request SET outcome = ?, bytes = ?, width_px = ?, finished_at = ? WHERE snapshot_request_id = ?")
                    .param(outcome).param(bytes).param(width == null ? null : width.shortValue())
                    .param(OffsetDateTime.ofInstant(clock.instant(), ZoneOffset.UTC)).param(p.requestId()).update();
            commands.finish(p.issued().commandId(), commandState, outcome, null);
            audit.user("devices.snapshot.requested", "snapshot_request", p.requestId(), spaceId, actorId,
                    detail(nodeId, purpose, reason, outcome, bytes));
        });
        count(purpose, outcome);
        Timer.builder("spazia_snapshot_latency_seconds").tag("purpose", purpose).register(meters)
                .record(Duration.between(p.startedAt(), clock.instant()));
    }

    private static Map<String, Object> detail(UUID nodeId, String purpose, String reason, String outcome, Integer bytes) {
        Map<String, Object> d = new LinkedHashMap<>();
        d.put("node_id", nodeId.toString());
        d.put("purpose", purpose);
        d.put("reason", reason);
        d.put("outcome", outcome);
        d.put("bytes", bytes);
        return d;
    }

    private void count(String purpose, String outcome) {
        meters.counter("spazia_snapshot_requests_total", "purpose", purpose, "outcome", outcome).increment();
    }
}
