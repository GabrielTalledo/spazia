package pe.edu.pucp.tesis.spazia.reporting;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** Puerto de lectura de partes diarios para componer el correo (SPEC-021 §2.2): hechos y narración ya verificados, por espacio. */
public interface DailyOpsReports {

    List<DailyOpsView> byIds(List<UUID> dailyOpsReportIds);

    /** {@code narrative} está vacío sin IA. */
    record DailyOpsView(UUID dailyOpsReportId, UUID spaceId, String spaceName, LocalDate reportDate, List<Section> sections,
                        List<String> narrative) {
    }

    record Section(String section, String label, List<FactLine> facts) {
    }

    record FactLine(String label, String formattedValue) {
    }
}
