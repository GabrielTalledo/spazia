package pe.edu.pucp.tesis.spazia.reporting.internal.daily;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import pe.edu.pucp.tesis.spazia.reporting.Narration;
import pe.edu.pucp.tesis.spazia.reporting.ReportNarrator;

/** Parte diario con un modelo falso que inventa una cifra: ese párrafo no aparece y el resto sí (SPEC-021 R15, INV-09). */
@SpringBootTest
class DailyOpsNarrationTest {

    @Autowired
    DailyOpsService service;

    @Autowired
    JdbcClient jdbc;

    @MockitoBean
    ReportNarrator narrator;

    @Test
    @DisplayName("R15: se descarta el párrafo con una cifra no verificada y se conserva el verificado")
    void inventedFigureIsDropped() {
        UUID space = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO space (space_id, name, slug, kind, capacity, opening_hours, color, public_data_enabled, status)
                VALUES (:s, 'Losa', :slug, 'court', 20, CAST('{}' AS jsonb), '#112233', false, 'active')
                """).param("s", space).param("slug", space.toString().replace("-", "").substring(0, 10)).update();
        var good = new Narration.Paragraph("Ayer hubo 0 reservas.",
                List.of(new Narration.Figure("0", 10, 11, BigDecimal.ZERO, "yesterday.0", true)));
        var invented = new Narration.Paragraph("Ayer vinieron 57 personas.",
                List.of(new Narration.Figure("57", 14, 16, BigDecimal.valueOf(57), null, false)));
        when(narrator.narrate(any())).thenReturn(new Narration(Narration.Status.OK, List.of(good, invented), 1, "modelo", "v1", false,
                BigDecimal.ZERO, null));

        service.generate(LocalDate.of(2033, 6, 7));

        UUID id = jdbc.sql("SELECT daily_ops_report_id FROM daily_ops_report WHERE space_id = ?").param(space).query(UUID.class)
                .single();
        assertThat(service.byIds(List.of(id)).getFirst().narrative()).containsExactly("Ayer hubo 0 reservas.");
    }
}
