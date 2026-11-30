package pe.edu.pucp.tesis.spazia.devices.internal;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import software.amazon.awssdk.services.cloudwatch.CloudWatchClient;
import software.amazon.awssdk.services.cloudwatch.model.StandardUnit;

/**
 * Alimenta la alarma de cuarentena (INV-15, CP-39, SPEC-027 §2.5): cada minuto publica en {@code Spazia/Core} cuántos nodos están en
 * cuarentena o cortados, también cuando es cero, para que la alarma vuelva a su estado normal. Sin cliente (nube ausente) no publica.
 */
class QuarantineMetric {

    static final String NAMESPACE = "Spazia/Core";
    static final String NAME = "QuarantinedNodes";
    private static final Logger LOG = LoggerFactory.getLogger(QuarantineMetric.class);

    private final JdbcClient jdbc;
    private final CloudWatchClient cloudWatch;

    QuarantineMetric(JdbcClient jdbc, CloudWatchClient cloudWatch) {
        this.jdbc = jdbc;
        this.cloudWatch = cloudWatch;
    }

    @Scheduled(fixedDelay = 60000, initialDelay = 30000)
    void publish() {
        if (cloudWatch == null) {
            return;
        }
        try {
            double nodes = jdbc.sql("SELECT count(*) FROM node WHERE quarantine_state IS NOT NULL").query(Long.class).single();
            cloudWatch.putMetricData(request -> request.namespace(NAMESPACE)
                    .metricData(datum -> datum.metricName(NAME).unit(StandardUnit.COUNT).value(nodes)));
        } catch (RuntimeException e) {
            LOG.warn("No se publicó la métrica de cuarentena; se reintenta en 60 s", e);
        }
    }
}
