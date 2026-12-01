package pe.edu.pucp.tesis.spazia.assistant.internal.visit;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

/** CAMBIO-019: respuesta por reglas en un espacio abierto y en uno cerrado (sin clima ni índice UV). */
class VisitFactsTest {

    @Test
    void respondePorReglasConOcupacionLluviaYUv() {
        VisitFacts open = new VisitFacts(true, 4, 20, "low", null, null, true, 22.4, "°C", "16:00", 70, 7.6, List.of());
        assertThat(open.ruleAnswer()).isEqualTo("Sí, es un buen momento: la ocupación es baja (4 de 20 personas). "
                + "Ten en cuenta: lluvia probable a las 16:00; índice UV 8, usa protección solar.");
    }

    @Test
    void enUnCerradoNoHablaDelClimaNiAdmiteQueElModeloLoHaga() {
        VisitFacts closed = new VisitFacts(true, 18, 20, "high", null, null, false, null, "°C", null, null, null, List.of());
        assertThat(closed.ruleAnswer()).isEqualTo("Quizá convenga esperar: la ocupación es alta (18 de 20 personas).");
        assertThat(closed.admits("Conviene ir, aunque puede llover.")).isFalse();
        assertThat(closed.admits("Conviene esperar: la ocupación es alta.")).isTrue();
    }
}
