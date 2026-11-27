package pe.edu.pucp.tesis.spazia.shared.metrics;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Metas de los SLO de la vista de salud. Los maestros fijan la disponibilidad (RNF-08 c) y el retraso (RNF-01); la latencia de la
 * API y la tasa de errores son [SUPUESTO] de D-19 hasta medirlas en PV-03.
 */
@ConfigurationProperties("spazia.metrics.slo")
record SloProperties(Double apiP95Ms, Double errorRate5xxMax, Double ingestLagP95Seconds, Double availability) {

    SloProperties {
        apiP95Ms = apiP95Ms == null ? 2000.0 : apiP95Ms;
        errorRate5xxMax = errorRate5xxMax == null ? 0.01 : errorRate5xxMax;
        ingestLagP95Seconds = ingestLagP95Seconds == null ? 150.0 : ingestLagP95Seconds;
        availability = availability == null ? 0.995 : availability;
    }
}
