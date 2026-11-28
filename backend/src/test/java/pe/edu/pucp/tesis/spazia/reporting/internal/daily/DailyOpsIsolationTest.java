package pe.edu.pucp.tesis.spazia.reporting.internal.daily;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import pe.edu.pucp.tesis.spazia.booking.ExpectedCondition;
import pe.edu.pucp.tesis.spazia.booking.ExpectedConditionSource;

/** La falla de un espacio no deja sin parte a los demás, y la condición de confort se escribe en español (SPEC-021 R15, FE-113). */
@SpringBootTest
class DailyOpsIsolationTest {

    @Autowired
    DailyOpsService service;

    @Autowired
    JdbcClient jdbc;

    @MockitoBean
    ExpectedConditionSource conditions;

    @Test
    @DisplayName("Parte diario: aísla el espacio que falla, avisa del fallo y rotula los cinco niveles de confort")
    void oneFailureDoesNotStopTheRest() {
        UUID broken = space("Anexo con falla");
        UUID healthy = space("Zona sana");
        LocalDate date = LocalDate.of(2033, 7, 12);
        when(conditions.expected(any(), any(), any())).thenReturn(ExpectedCondition.insufficient());
        when(conditions.expected(eq(broken), any(), any())).thenThrow(new IllegalStateException("fallo simulado"));

        Map<String, String> levels = Map.of("low", "Baja", "moderate", "Moderada", "high", "Alta", "very_high", "Muy alta",
                "extreme", "Extrema");
        levels.forEach((level, label) -> {
            when(conditions.expected(eq(healthy), any(), any())).thenReturn(new ExpectedCondition(level, "hourly_profile", 6));

            assertThatThrownBy(() -> service.generate(date)).isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("1 espacio");

            UUID report = jdbc.sql("SELECT daily_ops_report_id FROM daily_ops_report WHERE space_id = ? AND report_date = ?")
                    .params(healthy, date).query(UUID.class).single();
            assertThat(service.byIds(List.of(report)).getFirst().sections()).flatExtracting(s -> s.facts())
                    .filteredOn(f -> f.label().equals("Condición esperada al mediodía")).extracting(f -> f.formattedValue())
                    .containsExactly(label);
        });
        assertThat(jdbc.sql("SELECT count(*) FROM daily_ops_report WHERE space_id = ?").param(broken).query(Long.class).single())
                .isZero();
        jdbc.sql("UPDATE space SET status = 'archived' WHERE space_id IN (?, ?)").params(broken, healthy).update();
    }

    private UUID space(String name) {
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO space (space_id, name, slug, kind, capacity, opening_hours, color, public_data_enabled, status)
                VALUES (:s, :name, :slug, 'court', 20, CAST('{}' AS jsonb), '#112233', false, 'active')
                """).param("s", id).param("name", name).param("slug", id.toString().replace("-", "").substring(0, 12)).update();
        return id;
    }
}
