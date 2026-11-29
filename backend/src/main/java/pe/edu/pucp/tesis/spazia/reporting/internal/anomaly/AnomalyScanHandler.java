package pe.edu.pucp.tesis.spazia.reporting.internal.anomaly;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import pe.edu.pucp.tesis.spazia.scheduling.ScheduledTaskHandler;
import pe.edu.pucp.tesis.spazia.scheduling.TaskType;
import pe.edu.pucp.tesis.spazia.space.SpaceDirectory;

/**
 * Tarea {@code anomaly_scan} (SPEC-028 §2.2, D-16): a las 02:00 de Lima revisa el día anterior de cada espacio activo y purga lo
 * vencido. Idempotente por la unicidad de {@code anomaly}: un reintento repite la ventana sin duplicar.
 */
@Component
class AnomalyScanHandler implements ScheduledTaskHandler {

    private final AnomalyService service;
    private final SpaceDirectory spaces;
    private final JdbcClient jdbc;

    AnomalyScanHandler(AnomalyService service, SpaceDirectory spaces, JdbcClient jdbc) {
        this.service = service;
        this.spaces = spaces;
        this.jdbc = jdbc;
    }

    @Override
    public TaskType type() {
        return TaskType.ANOMALY_SCAN;
    }

    @Override
    public void run(TaskContext context) {
        List<UUID> targets = jdbc.sql("SELECT space_id FROM space WHERE status = 'active'").query(UUID.class).list();
        RuntimeException failure = null;
        for (UUID space : targets) {
            try {
                LocalDate yesterday = context.scheduledFor().atZone(spaces.timezone(space)).toLocalDate().minusDays(1);
                service.scan(space, yesterday);
            } catch (RuntimeException e) {
                // El fallo de un espacio no deja sin revisar a los demás; la tarea falla al final y se reintenta.
                failure = e;
            }
        }
        service.purgeExpired();
        if (failure != null) {
            throw failure;
        }
    }
}
