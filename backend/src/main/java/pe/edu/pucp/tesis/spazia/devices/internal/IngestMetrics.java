package pe.edu.pucp.tesis.spazia.devices.internal;

import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.stereotype.Component;
import pe.edu.pucp.tesis.spazia.devices.RejectReason;

/** Métricas de la ingesta (SPEC-006 §2): mensajes por resultado, duplicados descartados y rechazados por motivo (R47). */
@Component
class IngestMetrics {

    private final MeterRegistry registry;

    IngestMetrics(MeterRegistry registry) {
        this.registry = registry;
    }

    void outcome(String outcome) {
        registry.counter("ingest_messages_total", "outcome", outcome).increment();
    }

    void duplicates(int count) {
        if (count > 0) {
            registry.counter("ingest_duplicates_total").increment(count);
        }
    }

    void rejected(RejectReason reason) {
        registry.counter("ingest_rejected_total", "reason", reason.code()).increment();
        // Nombre de SPEC-027 §2.5 para los tableros de la flota (rechazos de nodos dados de baja incluidos).
        registry.counter("devices.ingest.rejected", "reason", reason.code()).increment();
    }
}
