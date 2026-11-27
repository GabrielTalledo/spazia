package pe.edu.pucp.tesis.spazia.reporting.internal.reports;

import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import pe.edu.pucp.tesis.spazia.scheduling.ScheduledTaskHandler;
import pe.edu.pucp.tesis.spazia.scheduling.TaskType;
import pe.edu.pucp.tesis.spazia.space.SpaceDirectory;

/**
 * Tareas REPORT y BULLETIN del planificador (SD-09, F-05, FE-73). El periodo se calcula en la zona del espacio respecto de la ventana:
 * {@code daily} es el día anterior, {@code weekly} los 7 días cerrados y {@code monthly} el mes anterior. Parámetros: {@code period},
 * {@code format} (pdf, csv o xlsx) y {@code sections}. El boletín es un PDF semanal de resumen, ambiente y ocupación [SUPUESTO].
 */
@Configuration
class ReportTaskHandlers {

    static final Set<String> FORMATS = Set.of("pdf", "csv", "xlsx");
    static final List<String> BULLETIN_SECTIONS = List.of("summary", "environment", "occupancy");

    @Bean
    ScheduledTaskHandler reportTaskHandler(ReportService service, SpaceDirectory spaces) {
        return new Handler(TaskType.REPORT, service, spaces);
    }

    @Bean
    ScheduledTaskHandler bulletinTaskHandler(ReportService service, SpaceDirectory spaces) {
        return new Handler(TaskType.BULLETIN, service, spaces);
    }

    record Period(String kind, LocalDate from, LocalDate to) {
    }

    /** Periodo cerrado anterior a {@code today} según su tipo. */
    static Period period(String kind, LocalDate today) {
        return switch (kind) {
            case "daily" -> new Period("daily", today.minusDays(1), today.minusDays(1));
            case "monthly" -> new Period("monthly", today.minusMonths(1).withDayOfMonth(1), today.withDayOfMonth(1).minusDays(1));
            default -> new Period("weekly", today.minusDays(7), today.minusDays(1));
        };
    }

    private record Handler(TaskType type, ReportService service, SpaceDirectory spaces) implements ScheduledTaskHandler {

        @Override
        public void run(TaskContext c) throws Exception {
            UUID space = c.spaceId().orElseThrow(() -> new IllegalStateException("El reporte programado necesita un espacio."));
            LocalDate today = c.scheduledFor().atZone(spaces.timezone(space)).toLocalDate();
            boolean bulletin = type == TaskType.BULLETIN;
            Period p = period(bulletin ? "weekly" : String.valueOf(c.params().getOrDefault("period", "weekly")), today);
            String format = bulletin ? "pdf" : String.valueOf(c.params().getOrDefault("format", "pdf"));
            if (!FORMATS.contains(format)) {
                throw new IllegalArgumentException("Formato de reporte no válido en los parámetros de la tarea.");
            }
            List<String> sections = bulletin ? BULLETIN_SECTIONS : sections(c.params().get("sections"));
            service.forTaskRun(c.taskRunId(), space, bulletin ? "bulletin" : p.kind(), p.from(), p.to(), format, sections);
        }

        private static List<String> sections(Object raw) {
            return raw instanceof List<?> l ? l.stream().map(String::valueOf).filter(ReportService.ALL_SECTIONS::contains).toList()
                    : List.of();
        }
    }
}
