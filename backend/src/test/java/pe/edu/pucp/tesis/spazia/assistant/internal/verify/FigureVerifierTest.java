package pe.edu.pucp.tesis.spazia.assistant.internal.verify;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Verificador de cifras: omite lo que no respaldan las herramientas y admite horas de la pregunta y fecha actual (R5, X-27). */
class FigureVerifierTest {

    private static final Instant NOW = Instant.parse("2026-11-28T20:30:00Z"); // 15:30 en Lima

    @Test
    void figureWithoutBackingIsOmittedAndCounted() {
        FigureVerifier verifier = new FigureVerifier("¿Cómo estará a las 13 h?", NOW);
        verifier.admitResult(Map.of("mean", 21.43, "occupancy_ratio", 0.25, "items", List.of(1, 2, 3)));

        FigureVerifier.Result result = verifier.verify(
                "La temperatura media fue 21,4 °C a las 13 h. La ocupación fue de 25 %. Hubo 57 visitas ayer.");

        assertThat(result.omitted()).isEqualTo(1);
        assertThat(result.text()).contains("21,4 °C a las 13 h").contains("25 %").doesNotContain("57")
                .contains(FigureVerifier.OMITTED);
    }

    /** Caso real de PV-08: la máxima con dos decimales se descartaba; una cifra inventada en otra frase sigue omitida (INV-09). */
    @Test
    void maximumWithDecimalsAndDerivedFiguresAreKeptWhileInventedOneIsOmitted() {
        FigureVerifier verifier = new FigureVerifier("¿Cuál fue la temperatura máxima ayer?", NOW);
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("variable", "air_temperature");
        summary.put("from", "2026-11-27T05:00:00Z");
        summary.put("to", "2026-11-28T05:00:00Z");
        summary.put("unit", "°C");
        summary.put("mean", 22.17);
        summary.put("min", 16.8);
        summary.put("max", 28.42);
        summary.put("p50", 22.3);
        summary.put("p90", 26.91);
        summary.put("p95", 27.6);
        summary.put("n", 1432);
        verifier.admitResult(summary);

        FigureVerifier.Result result = verifier.verify("Ayer, 27 de noviembre, la temperatura máxima fue de 28,42 °C y la media de "
                + "22,2 °C. El percentil 90 fue 26.9 °C; entre la máxima y la mínima hubo 11,6 °C de diferencia. "
                + "Se usaron 1.432 lecturas en 24 horas. La humedad llegó a 63 %.");

        assertThat(result.omitted()).isEqualTo(1);
        assertThat(result.text()).contains("28,42 °C").contains("22,2 °C").contains("percentil 90 fue 26.9").contains("11,6 °C")
                .contains("1.432 lecturas").doesNotContain("63").contains(FigureVerifier.OMITTED);
    }

    /** Cifras dentro de listas y mapas anidados: participación, cambio relativo, franja horaria en 12 h y valor inventado. */
    @Test
    void nestedFiguresAndLegitimateDerivationsAreBacked() {
        FigureVerifier verifier = new FigureVerifier("¿Cómo va la ocupación?", NOW);
        verifier.admitResult(Map.of("groups", List.of(Map.of("key", "2026-11-27",
                "indicators", List.of(Map.of("day", "2026-11-27", "value", 45, "capacity", 60))))));
        verifier.admitResult(Map.of("a", Map.of("mean", 20.0, "n", 1440), "b", Map.of("mean", 22.5, "n", 1440),
                "diff_abs", 2.5, "diff_rel", 0.125));
        verifier.admitResult(Map.of("hours", List.of(Map.of("hour", 14, "p50", 26.1, "n", 30))));

        FigureVerifier.Result kept = verifier.verify("El 27 hubo 45 reservas, el 75 % del aforo de 60. "
                + "La media subió 12,5 %, de 20 °C a 22,5 °C. De 2 a 3 p. m. la mediana fue 26,1 °C.");
        FigureVerifier.Result invented = verifier.verify("La media subió 2,5 °C. El pico fue de 31,7 °C.");

        assertThat(kept.omitted()).isZero();
        assertThat(invented.omitted()).isEqualTo(1);
        assertThat(invented.text()).contains("2,5 °C").doesNotContain("31,7");
    }

    /** Las herramientas excluyen el fin: el último día incluido tiene respaldo, solo si el fin cae a las 00:00 de Lima. */
    @Test
    void lastIncludedDayIsBackedOnlyForAnExclusiveEndAtLimaMidnight() {
        FigureVerifier wholeDays = new FigureVerifier("¿Qué hubo en esas fechas?", NOW);
        wholeDays.admitResult(Map.of("from", "2026-10-26T05:00:00Z", "to", "2026-11-01T05:00:00Z"));
        FigureVerifier partialDay = new FigureVerifier("¿Qué hubo en esas fechas?", NOW);
        partialDay.admitResult(Map.of("from", "2026-10-26T05:00:00Z", "to", "2026-11-01T15:00:00Z"));

        String answer = "Del 26 de octubre al 31 de octubre no hubo avisos.";

        assertThat(wholeDays.verify(answer).omitted()).isZero();
        assertThat(wholeDays.verify("El 29 de octubre hubo avisos.").omitted()).isEqualTo(1);
        assertThat(partialDay.verify(answer).omitted()).isEqualTo(1);
    }

    @Test
    void currentLimaDateAndTimeAreAdmittedAndLinksAreRemoved() {
        FigureVerifier verifier = new FigureVerifier("¿Cómo está ahora?", NOW);

        FigureVerifier.Result result = verifier.verify("Hoy 28 de noviembre de 2026 a las 15:30 está despejado. "
                + "Mira [el detalle](https://ejemplo.test/x) o www.ejemplo.test");

        assertThat(result.omitted()).isZero();
        assertThat(result.text()).contains("28 de noviembre de 2026 a las 15:30").contains("el detalle")
                .doesNotContain("https://").doesNotContain("www.");
    }
}
