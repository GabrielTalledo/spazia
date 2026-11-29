package pe.edu.pucp.tesis.spazia.devices.internal;

import com.networknt.schema.Error;
import java.time.Clock;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import pe.edu.pucp.tesis.spazia.devices.HandlerResult;
import pe.edu.pucp.tesis.spazia.devices.NodeMessage;
import pe.edu.pucp.tesis.spazia.devices.NodeMessageHandler;
import pe.edu.pucp.tesis.spazia.devices.RejectReason;
import pe.edu.pucp.tesis.spazia.devices.RejectedMessageException;
import pe.edu.pucp.tesis.spazia.shared.HopLog;
import pe.edu.pucp.tesis.spazia.shared.LogSpace;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Procesa un mensaje de la cola en una sola transacción (decisión 2 del lote, INV-01, INV-02): valida el cuerpo, resuelve nodo y
 * espacio en el servidor (INV-06, R18) y lo entrega al manejador de su tipo. Si algo falla, la transacción se deshace.
 */
@Component
class IngestPipeline implements MessageProcessor {

    private static final Logger LOG = LoggerFactory.getLogger(IngestPipeline.class);
    private static final List<String> RULE_FIELDS = List.of("space_id", "node_id", "kind", "received_at");
    private static final Set<String> KINDS = Set.of("readings", "occupancy", "heartbeat", "event", "ack", "presence", "validation", "csr");
    private static final String CHECK_VIOLATION = "23514";

    private final JsonMapper mapper;
    private final NodeSchemaValidator validator;
    private final NodeDirectory directory;
    private final TransactionTemplate transaction;
    private final Map<String, NodeMessageHandler> handlers = new HashMap<>();
    private final IngestMetrics metrics;
    private final RateGuard rateGuard;
    private final Clock clock;
    private final LinkService link;

    IngestPipeline(JsonMapper mapper, NodeSchemaValidator validator, NodeDirectory directory, TransactionTemplate transaction,
                   List<NodeMessageHandler> handlers, IngestMetrics metrics, RateGuard rateGuard, Clock clock, LinkService link) {
        this.link = link;
        this.mapper = mapper;
        this.validator = validator;
        this.directory = directory;
        this.transaction = transaction;
        this.metrics = metrics;
        this.rateGuard = rateGuard;
        this.clock = clock;
        handlers.forEach(h -> this.handlers.put(h.kind(), h));
    }

    @Override
    public Result process(String body, Map<String, String> attributes, Instant sentToQueueAt) {
        try {
            Parsed parsed = parse(body, attributes, sentToQueueAt);
            MDC.put("msg_id", parsed.body.path("msg_id").asString(""));
            MDC.put("traceparent", parsed.body.path("traceparent").asString(""));
            hopMarks(parsed, sentToQueueAt);
            // La presencia la emite IoT Core, no el nodo: no cuenta para su tasa (INV-15).
            if (!parsed.kind.equals("presence") && !rateGuard.admit(parsed.nodeId, parsed.receivedAt)) {
                throw new RejectedMessageException(RejectReason.RATE_LIMITED, "nodo " + parsed.nodeId + " sobre su tasa");
            }
            HandlerResult result = transaction.execute(status -> deliver(parsed));
            HopLog.mark("commit", MDC.get("traceparent"), clock.millis(), null);
            metrics.duplicates(result.duplicates());
            for (RejectReason reason : result.rejected()) {
                metrics.rejected(reason);
                LOG.warn("Variable rechazada: motivo={}", reason.code());
            }
            metrics.outcome("accepted");
            return new Result(true, null);
        } catch (RejectedMessageException e) {
            return rejected(e.reason(), e.getMessage());
        } catch (DataIntegrityViolationException e) {
            if (isMissingPartition(e)) {
                return rejected(RejectReason.PARTITION_OUT_OF_RANGE, "sin partición para la marca de tiempo");
            }
            throw e;
        } finally {
            MDC.remove("msg_id");
            MDC.remove("traceparent");
        }
    }

    /** Marcas de ingesta (regla de IoT Core), cola (SentTimestamp) y recepción del consumidor (DLT-020). */
    private void hopMarks(Parsed p, Instant sentToQueueAt) {
        String trace = MDC.get("traceparent");
        HopLog.mark("ingest", trace, p.receivedAt.toEpochMilli(), null);
        if (sentToQueueAt != null) {
            HopLog.mark("sqs_sent", trace, sentToQueueAt.toEpochMilli(), null);
        }
        HopLog.mark("consumer_recv", trace, clock.millis(), null);
    }

    private Result rejected(RejectReason reason, String detail) {
        metrics.rejected(reason);
        metrics.outcome("rejected");
        LOG.warn("Mensaje rechazado: motivo={} detalle={}", reason.code(), detail);
        return new Result(false, reason);
    }

    private static boolean isMissingPartition(Throwable e) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (t instanceof java.sql.SQLException sql && CHECK_VIOLATION.equals(sql.getSQLState())
                    && String.valueOf(sql.getMessage()).contains("no partition")) {
                return true;
            }
        }
        return false;
    }

    private HandlerResult deliver(Parsed p) {
        Optional<NodeDirectory.Resolved> node = directory.resolve(p.nodeId, p.receivedAt);
        if (node.isEmpty()) {
            if (directory.retired(p.nodeId)) {
                throw new RejectedMessageException(RejectReason.RETIRED, "nodo " + p.nodeId + " dado de baja");
            }
            throw new RejectedMessageException(RejectReason.UNKNOWN_NODE, "nodo " + p.nodeId + " inexistente");
        }
        UUID space = node.get().spaceId();
        boolean presence = p.kind.equals("presence");
        if (space == null && !presence && !rotation(p)) {
            throw new RejectedMessageException(RejectReason.UNASSIGNED_NODE, "nodo " + p.nodeId + " sin asignación vigente");
        }
        try (LogSpace ignored = LogSpace.open(space)) {
            return dispatch(p, space, presence);
        }
    }

    /** La rotación del certificado no depende del espacio: un nodo sin asignación también renueva el suyo (SPEC-027 R5). */
    private static boolean rotation(Parsed p) {
        return p.kind.equals("csr")
                || p.kind.equals("event") && "certificate_rotated".equals(p.body.path("code").asString(""));
    }

    private HandlerResult dispatch(Parsed p, UUID space, boolean presence) {
        NodeMessageHandler handler = handlers.get(p.kind);
        if (handler == null) {
            // Sin manejador el mensaje no puede perderse: se reintenta y, agotados los recibos, pasa a la cola de fallidos.
            throw new IllegalStateException("sin manejador para el tipo " + p.kind);
        }
        JsonNode b = p.body;
        JsonNode trace = b.get("traceparent");
        NodeMessage message = new NodeMessage(p.nodeId, space, p.kind, p.receivedAt,
                presence ? null : UUID.fromString(b.path("msg_id").asString()),
                presence ? null : Instant.parse(b.path("sent_at").asString()),
                presence ? null : b.path("reason").asString(),
                presence ? 0 : b.path("config_version").asInt(),
                trace == null ? null : trace.asString(), b);
        HandlerResult result = handler.handle(message);
        if (!presence) {
            // R48: cualquier mensaje del nodo, no solo el latido, es señal de vida y lo devuelve a online con una sola transición.
            link.touch(p.nodeId, space, p.receivedAt);
        }
        return result;
    }

    private Parsed parse(String raw, Map<String, String> attributes, Instant sentToQueueAt) {
        JsonNode root;
        try {
            root = mapper.readTree(raw);
        } catch (RuntimeException e) {
            throw new RejectedMessageException(RejectReason.SCHEMA_INVALID, "el cuerpo no es JSON");
        }
        if (!(root instanceof ObjectNode object)) {
            throw new RejectedMessageException(RejectReason.SCHEMA_INVALID, "el cuerpo no es un objeto");
        }
        // Antes de validar, para que el registro del rechazo por esquema lleve el msg_id (decisión 15).
        MDC.put("msg_id", object.path("msg_id").asString(""));
        String kind = text(object, attributes, "kind");
        UUID nodeId = uuid(text(object, attributes, "node_id"));
        if (kind == null || !KINDS.contains(kind) || nodeId == null) {
            throw new RejectedMessageException(RejectReason.SCHEMA_INVALID, "faltan node_id o kind válidos");
        }
        Instant receivedAt = receivedAt(object, attributes, sentToQueueAt);
        if (kind.equals("presence")) {
            // La presencia la emite IoT Core: su esquema incluye los campos que agrega la regla.
            object.put("node_id", nodeId.toString());
            object.put("kind", kind);
        } else {
            for (String field : RULE_FIELDS) {
                object.remove(field);
            }
        }
        List<Error> errors = validator.validate(kind, object);
        if (!errors.isEmpty()) {
            throw new RejectedMessageException(RejectReason.SCHEMA_INVALID, errors.get(0).getMessage());
        }
        return new Parsed(nodeId, kind, receivedAt, object);
    }

    private static String text(ObjectNode body, Map<String, String> attributes, String field) {
        JsonNode node = body.get(field);
        if (node != null && node.isString()) {
            return node.asString();
        }
        return attributes.get(field);
    }

    private static UUID uuid(String value) {
        try {
            return value == null ? null : UUID.fromString(value);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /** {@code received_at} lo fija la regla (timestamp() en milisegundos); si falta, el instante en que la cola recibió el mensaje. */
    private Instant receivedAt(ObjectNode body, Map<String, String> attributes, Instant sentToQueueAt) {
        JsonNode node = body.get("received_at");
        try {
            if (node != null && node.isNumber()) {
                return Instant.ofEpochMilli(node.asLong());
            }
            String text = node != null && node.isString() ? node.asString() : attributes.get("received_at");
            if (text != null) {
                return text.chars().allMatch(Character::isDigit) ? Instant.ofEpochMilli(Long.parseLong(text)) : Instant.parse(text);
            }
        } catch (RuntimeException e) {
            throw new RejectedMessageException(RejectReason.SCHEMA_INVALID, "received_at ilegible");
        }
        return sentToQueueAt != null ? sentToQueueAt : clock.instant();
    }

    private record Parsed(UUID nodeId, String kind, Instant receivedAt, JsonNode body) {
    }
}
