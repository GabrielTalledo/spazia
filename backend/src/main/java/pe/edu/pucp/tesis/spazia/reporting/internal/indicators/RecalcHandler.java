package pe.edu.pucp.tesis.spazia.reporting.internal.indicators;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import pe.edu.pucp.tesis.spazia.scheduling.ScheduledTaskHandler;
import pe.edu.pucp.tesis.spazia.scheduling.TaskType;
import pe.edu.pucp.tesis.spazia.space.SpaceDirectory;

/**
 * Tarea RECALC del planificador (SD-09, RF-15): reescribe {@code indicator_day} de los últimos días cerrados del espacio de la tarea
 * o de todos los espacios activos. Es idempotente: repetir la ventana reescribe los mismos valores con los mismos datos.
 */
@Component
class RecalcHandler implements ScheduledTaskHandler {

    static final int DEFAULT_DAYS = 3;
    static final int MAX_DAYS = IndicatorService.RETENTION_DAYS;

    private final IndicatorService service;
    private final SpaceDirectory spaces;
    private final JdbcClient jdbc;

    RecalcHandler(IndicatorService service, SpaceDirectory spaces, JdbcClient jdbc) {
        this.service = service;
        this.spaces = spaces;
        this.jdbc = jdbc;
    }

    @Override
    public TaskType type() {
        return TaskType.RECALC;
    }

    @Override
    public void run(TaskContext context) {
        int days = Math.max(1, Math.min(MAX_DAYS, context.params().get("days") instanceof Number n ? n.intValue() : DEFAULT_DAYS));
        List<UUID> targets = context.spaceId().map(List::of)
                .orElseGet(() -> jdbc.sql("SELECT space_id FROM space WHERE status = 'active'").query(UUID.class).list());
        for (UUID space : targets) {
            LocalDate today = context.scheduledFor().atZone(spaces.timezone(space)).toLocalDate();
            service.recalc(space, today.minusDays(days), today.minusDays(1));
        }
    }
}
