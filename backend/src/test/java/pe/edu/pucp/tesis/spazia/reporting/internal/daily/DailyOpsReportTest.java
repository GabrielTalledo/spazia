package pe.edu.pucp.tesis.spazia.reporting.internal.daily;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Parte diario: una fila por espacio y fecha, idempotente y útil sin narración (SPEC-021 R13, RF-28). */
@SpringBootTest
class DailyOpsReportTest {

    @Autowired
    DailyOpsService service;

    @Autowired
    JdbcClient jdbc;

    @Test
    @DisplayName("Parte diario: repetir la ejecución no duplica y conserva hechos de ayer y de hoy")
    void oneReportPerSpaceAndDay() {
        UUID space = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO space (space_id, name, slug, kind, capacity, opening_hours, color, public_data_enabled, status)
                VALUES (:s, 'Losa', :slug, 'court', 20, CAST('{}' AS jsonb), '#112233', false, 'active')
                """).param("s", space).param("slug", space.toString().replace("-", "").substring(0, 10)).update();
        LocalDate date = LocalDate.of(2032, 5, 4);

        service.generate(date);
        service.generate(date);

        assertThat(jdbc.sql("SELECT count(*) FROM daily_ops_report WHERE space_id = ? AND report_date = ?").params(space, date)
                .query(Long.class).single()).isEqualTo(1);
        UUID id = jdbc.sql("SELECT daily_ops_report_id FROM daily_ops_report WHERE space_id = ?").param(space).query(UUID.class)
                .single();
        var view = service.byIds(java.util.List.of(id)).getFirst();
        assertThat(view.sections()).extracting(s -> s.section()).containsExactly("yesterday", "today");
        assertThat(view.sections().getFirst().facts()).extracting(f -> f.label()).contains("Reservas", "Inasistencias");
    }
}
