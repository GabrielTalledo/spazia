package pe.edu.pucp.tesis.spazia.operations.internal;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import pe.edu.pucp.tesis.spazia.scheduling.ScheduledTaskHandler;
import pe.edu.pucp.tesis.spazia.scheduling.TaskType;

/**
 * Mantenimiento de particiones diarias de {@code app_log} y mensuales de {@code audit_log} (D-18, SD-09, DLT-025): crea las futuras y
 * aplica la retención llamando a {@code maintain_log_partitions()}, que corre con los privilegios del dueño. Idempotente: un reintento
 * de la misma ventana no cambia nada.
 */
@Component
class PartitionMaintenanceHandler implements ScheduledTaskHandler {

    private static final Logger LOG = LoggerFactory.getLogger(PartitionMaintenanceHandler.class);

    private final JdbcClient jdbc;

    PartitionMaintenanceHandler(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public TaskType type() {
        return TaskType.PARTITION_MAINTENANCE;
    }

    @Override
    public void run(TaskContext context) {
        jdbc.sql("SELECT maintain_log_partitions()").query().singleRow();
        LOG.info("Particiones de registros mantenidas (ejecución {})", context.taskRunId());
    }
}
