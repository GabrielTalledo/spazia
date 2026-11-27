package pe.edu.pucp.tesis.spazia.reporting.internal.reports;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Trabajador de la cola de reportes a pedido (FE-73): cada réplica reclama con {@code SKIP LOCKED} y genera hasta un lote por vuelta,
 * fuera de la petición que los pidió. Se apaga con {@code spazia.reports.worker-enabled=false} (las pruebas lo llaman directo).
 */
@Component
@ConditionalOnProperty(name = "spazia.reports.worker-enabled", havingValue = "true", matchIfMissing = true)
class ReportWorker {

    static final int BATCH = 5;

    private final ReportService service;

    ReportWorker(ReportService service) {
        this.service = service;
    }

    @Scheduled(fixedDelayString = "${spazia.reports.worker-interval-ms:30000}",
            initialDelayString = "${spazia.reports.worker-interval-ms:30000}")
    void drain() {
        int done = 0;
        while (done < BATCH && service.generateNext()) {
            done++;
        }
    }
}
