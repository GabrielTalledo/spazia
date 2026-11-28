package pe.edu.pucp.tesis.spazia.reporting.internal.summary;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import pe.edu.pucp.tesis.spazia.reporting.Fact;
import pe.edu.pucp.tesis.spazia.reporting.internal.reports.ReportContent;
import pe.edu.pucp.tesis.spazia.reporting.internal.reports.ReportStore;

/** SPEC-020 R4, R6 y T3: hechos deterministas en JSON canónico RFC 8785 y hash estable del contenido del reporte. */
class ReportFactsHashTest {

    private static final LocalDate FROM = LocalDate.parse("2026-11-01");
    private static final LocalDate TO = LocalDate.parse("2026-11-07");
    private static final ReportStore.Report REPORT = new ReportStore.Report(UUID.randomUUID(), UUID.randomUUID(), "weekly", FROM, TO,
            "pdf", List.of("occupancy", "environment"), "ready", null, null, null, null, null);

    @Test
    @DisplayName("Mismo reporte, mismo hash aunque las secciones lleguen en otro orden; otro valor cambia el hash")
    void sameReportSameHashInStableOrder() {
        ReportContent.Section occupancy = section("occupancy", "Ocupación", 12.5);
        ReportContent.Section environment = section("environment", "Ambiente", 21.0);

        ReportFacts.Snapshot a = facts(List.of(occupancy, environment)).of(REPORT);
        ReportFacts.Snapshot b = facts(List.of(environment, occupancy)).of(REPORT);
        ReportFacts.Snapshot changed = facts(List.of(section("occupancy", "Ocupación", 12.6), environment)).of(REPORT);

        assertThat(a.hash()).matches("^[0-9a-f]{64}$").isEqualTo(b.hash()).isNotEqualTo(changed.hash());
        assertThat(a.facts()).extracting(Fact::factId).containsExactly("environment.0", "occupancy.0", "period");
    }

    @Test
    @DisplayName("JSON canónico: claves en orden, números sin ceros sobrantes, nulos explícitos y escape mínimo")
    void canonicalJsonFollowsRfc8785() {
        String json = ReportFacts.canonical(List.of(new Fact("a.0", "Media \"semanal\"", new BigDecimal("12.50"), "%", null)));

        assertThat(json).isEqualTo("[{\"factId\":\"a.0\",\"label\":\"Media \\\"semanal\\\"\",\"text\":null,\"unit\":\"%\",\"value\":12.5}]");
    }

    private static ReportFacts facts(List<ReportContent.Section> sections) {
        ReportContent content = mock(ReportContent.class);
        when(content.build(any())).thenReturn(new ReportContent.Document("Cancha", FROM, TO, "weekly", sections));
        return new ReportFacts(content);
    }

    private static ReportContent.Section section(String key, String title, double value) {
        return new ReportContent.Section(key, title, List.of("Indicador", "Valor", "Unidad", "Detalle"),
                List.<Object[]>of(new Object[] {"Media", value, "personas", null}));
    }
}
