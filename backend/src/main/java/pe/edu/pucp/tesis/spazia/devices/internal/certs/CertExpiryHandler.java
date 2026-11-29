package pe.edu.pucp.tesis.spazia.devices.internal.certs;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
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
 * Tarea {@code cert_expiry} (SD-09, FE-54, SPEC-027 R4 y R5): publica un aviso una sola vez por certificado y umbral (30, 7 y 1 días) y,
 * con 14 días o menos, pide la rotación preventiva; repetir la ejecución no repite avisos ni abre otra rotación.
 */
@Component
class CertExpiryHandler implements ScheduledTaskHandler {

    private static final Logger LOG = LoggerFactory.getLogger(CertExpiryHandler.class);
    /** Antelación de la rotación preventiva [SUPUESTO] (SPEC-027 R5). */
    private static final Duration ROTATE_BEFORE = Duration.ofDays(14);

    private final JdbcClient jdbc;
    private final TransactionTemplate transaction;
    private final CertificateExpiryReader reader;
    private final CertificateStore store;
    private final RotationService rotations;
    private final ApplicationEventPublisher events;
    private final Clock clock;
    private final List<Integer> thresholds;

    CertExpiryHandler(JdbcClient jdbc, TransactionTemplate transaction, CertificateExpiryReader reader, CertificateStore store,
                      RotationService rotations, ApplicationEventPublisher events, Clock clock, MeterRegistry meters,
                      @Value("${spazia.devices.models.cert-expiry.thresholds:30,7,1}") List<Integer> thresholds) {
        this.jdbc = jdbc;
        this.transaction = transaction;
        this.reader = reader;
        this.store = store;
        this.rotations = rotations;
        this.events = events;
        this.clock = clock;
        this.thresholds = thresholds.stream().sorted().toList();
        Gauge.builder("devices.cert.days_left", this::fleetMinimumDaysLeft)
                .description("Días que faltan para el vencimiento del certificado activo más próximo de la flota")
                .register(meters);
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
        Optional<CertificateExpiryReader.Current> read = reader.current(node.nodeId());
        boolean rotate = Boolean.TRUE.equals(transaction.execute(tx -> {
            read.ifPresent(c -> store.insertActive(c.certificateId(), node.nodeId(), c.notBefore(), c.notAfter(), clock.instant()));
            Optional<CertificateStore.Certificate> active = store.active(node.nodeId());
            if (active.isEmpty()) {
                // Sin certificado registrado rige el vencimiento anotado en el nodo.
                withoutRecord(node);
                return false;
            }
            return recorded(node, active.get());
        }));
        if (rotate) {
            rotations.request(node.nodeId(), null);
        }
    }

    /** Avisa por el certificado activo y dice si corresponde pedir su rotación. */
    private boolean recorded(Node node, CertificateStore.Certificate active) {
        Instant notAfter = active.notAfter();
        if (!notAfter.equals(node.notAfter())) {
            jdbc.sql("UPDATE node SET cert_not_after = ? WHERE node_id = ?")
                    .params(notAfter.atOffset(ZoneOffset.UTC), node.nodeId()).update();
        }
        threshold(notAfter).ifPresent(days -> {
            int first = jdbc.sql("""
                    UPDATE node_certificate SET notice_days_sent = array_append(notice_days_sent, CAST(:days AS smallint))
                    WHERE certificate_id = :cert AND NOT EXISTS (SELECT 1 FROM unnest(notice_days_sent) s WHERE s <= :days)
                    """).param("days", days).param("cert", active.certificateId()).update();
            if (first == 1) {
                publish(node.nodeId(), notAfter, days);
            }
        });
        return !notAfter.isAfter(clock.instant().plus(ROTATE_BEFORE)) && store.openRotation(node.nodeId()).isEmpty();
    }

    private void withoutRecord(Node node) {
        if (node.notAfter() == null) {
            return;
        }
        threshold(node.notAfter()).ifPresent(days -> {
            int first = jdbc.sql("""
                    UPDATE node SET cert_notice_days = :days
                    WHERE node_id = :node AND (cert_notice_days IS NULL OR cert_notice_days > :days)
                    """).param("days", days).param("node", node.nodeId()).update();
            if (first == 1) {
                publish(node.nodeId(), node.notAfter(), days);
            }
        });
    }

    /** Umbral más estrecho ya cruzado; vacío si falta más que el mayor. */
    private OptionalInt threshold(Instant notAfter) {
        Duration left = Duration.between(clock.instant(), notAfter);
        return thresholds.stream().mapToInt(Integer::intValue).filter(days -> left.compareTo(Duration.ofDays(days)) <= 0).findFirst();
    }

    private void publish(UUID nodeId, Instant notAfter, int days) {
        Optional<UUID> space = jdbc.sql("SELECT space_id FROM node_assignment WHERE node_id = ? AND valid @> now()").param(nodeId)
                .query(UUID.class).optional();
        events.publishEvent(new CertificateExpiring(nodeId, space, notAfter, days));
        LOG.info("Certificado por vencer: nodo {} umbral {} días", nodeId, days);
    }

    private double fleetMinimumDaysLeft() {
        return jdbc.sql("""
                SELECT floor(extract(epoch FROM min(c.not_after) - now()) / 86400) FROM node_certificate c
                JOIN node n ON n.node_id = c.node_id AND n.status <> 'retired' WHERE c.status = 'active'
                """).query((rs, i) -> rs.getObject(1) == null ? Double.NaN : rs.getDouble(1)).single();
    }
}
