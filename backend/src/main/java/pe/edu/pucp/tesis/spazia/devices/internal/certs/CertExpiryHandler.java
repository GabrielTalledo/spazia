package pe.edu.pucp.tesis.spazia.devices.internal.certs;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import pe.edu.pucp.tesis.spazia.devices.CertificateExpiring;
import pe.edu.pucp.tesis.spazia.scheduling.ScheduledTaskHandler;
import pe.edu.pucp.tesis.spazia.scheduling.TaskType;

/**
 * Tarea {@code cert_expiry} (SD-09, FE-54, SPEC-023 R16): lee el vencimiento del certificado de cada nodo no retirado y publica un aviso
 * una sola vez por umbral (30, 7 y 1 días) y nodo; repetir la ejecución no repite avisos.
 */
@Component
class CertExpiryHandler implements ScheduledTaskHandler {

    private static final Logger LOG = LoggerFactory.getLogger(CertExpiryHandler.class);

    private final JdbcClient jdbc;
    private final TransactionTemplate transaction;
    private final CertificateExpiryReader reader;
    private final ApplicationEventPublisher events;
    private final Clock clock;
    private final List<Integer> thresholds;

    CertExpiryHandler(JdbcClient jdbc, TransactionTemplate transaction, CertificateExpiryReader reader, ApplicationEventPublisher events,
                      Clock clock, @Value("${spazia.devices.models.cert-expiry.thresholds:30,7,1}") List<Integer> thresholds) {
        this.jdbc = jdbc;
        this.transaction = transaction;
        this.reader = reader;
        this.events = events;
        this.clock = clock;
        this.thresholds = thresholds.stream().sorted().toList();
    }

    @Override
    public TaskType type() {
        return TaskType.CERT_EXPIRY;
    }

    private record Node(UUID nodeId, Instant notAfter) {
    }

    @Override
    public void run(TaskContext context) {
        List<Node> nodes = jdbc.sql("SELECT node_id, cert_not_after FROM node WHERE status <> 'retired' ORDER BY node_id")
                .query((rs, n) -> new Node(rs.getObject("node_id", UUID.class),
                        rs.getTimestamp("cert_not_after") == null ? null : rs.getTimestamp("cert_not_after").toInstant()))
                .list();
        RuntimeException failure = null;
        for (Node node : nodes) {
            try {
                check(node);
            } catch (RuntimeException e) {
                // Un nodo con error no impide revisar los demás; la ejecución queda fallida y se reintenta.
                LOG.warn("No se pudo revisar el certificado del nodo {}", node.nodeId(), e);
                failure = e;
            }
        }
        if (failure != null) {
            throw failure;
        }
    }

    private void check(Node node) {
        Optional<Instant> read = reader.notAfter(node.nodeId());
        Instant notAfter = read.orElse(node.notAfter());
        if (notAfter == null) {
            return;
        }
        transaction.executeWithoutResult(tx -> {
            if (!notAfter.equals(node.notAfter())) {
                // Certificado nuevo o renovado: los umbrales empiezan de cero.
                jdbc.sql("UPDATE node SET cert_not_after = ?, cert_notice_days = NULL WHERE node_id = ?")
                        .params(notAfter.atOffset(ZoneOffset.UTC), node.nodeId()).update();
            }
            threshold(notAfter).ifPresent(days -> notice(node.nodeId(), notAfter, days));
        });
    }

    /** Umbral más estrecho ya cruzado; vacío si falta más que el mayor. */
    private OptionalInt threshold(Instant notAfter) {
        Duration left = Duration.between(clock.instant(), notAfter);
        return thresholds.stream().mapToInt(Integer::intValue).filter(days -> left.compareTo(Duration.ofDays(days)) <= 0).findFirst();
    }

    private void notice(UUID nodeId, Instant notAfter, int days) {
        int first = jdbc.sql("""
                UPDATE node SET cert_notice_days = :days
                WHERE node_id = :node AND (cert_notice_days IS NULL OR cert_notice_days > :days)
                """).param("days", days).param("node", nodeId).update();
        if (first == 1) {
            Optional<UUID> space = jdbc.sql("SELECT space_id FROM node_assignment WHERE node_id = ? AND valid @> now()").param(nodeId)
                    .query(UUID.class).optional();
            events.publishEvent(new CertificateExpiring(nodeId, space, notAfter, days));
            LOG.info("Certificado por vencer: nodo {} umbral {} días", nodeId, days);
        }
    }
}
