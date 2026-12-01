package pe.edu.pucp.tesis.spazia.assistant.internal.visit;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;
import pe.edu.pucp.tesis.spazia.telemetry.ComfortIndex.Level;

/** CAMBIO-019: respuesta por reglas en un espacio abierto y en uno cerrado (sin clima ni índice UV). */
class VisitFactsTest {

    @Test
    void respondePorReglasConOcupacionLluviaYUv() {
        VisitFacts open = new VisitFacts(true, 4, 20, "low", null, null, true, 22.4, "°C", Level.LOW, false, "16:00", 70, 7.6,
                List.of());
        assertThat(open.ruleAnswer()).isEqualTo("Sí, es un buen momento: la ocupación es baja (4 de 20 personas). "
                + "Ten en cuenta: lluvia probable a las 16:00; temperatura de 22 °C; índice UV 8, usa protección solar.");
    }

    @Test
    void enUnCerradoNoHablaDelClimaNiAdmiteQueElModeloLoHaga() {
        VisitFacts closed = new VisitFacts(true, 18, 20, "high", null, null, false, null, "°C", null, false, null, null, null, List.of());
        assertThat(closed.ruleAnswer()).isEqualTo("Quizá convenga esperar: la ocupación es alta (18 de 20 personas).");
        assertThat(closed.admits("Conviene ir, aunque puede llover.")).isFalse();
        assertThat(closed.admits("Conviene esperar: la ocupación es alta.")).isTrue();
    }

    @Test
    void sinOcupacionNoEntregaElAforoNiAdmiteQueSePresenteComoActual() {
        VisitFacts unknown = new VisitFacts(true, null, 60, null, null, null, false, null, "°C", null, false, null, null, 5.0,
                List.of());
        assertThat(unknown.forModel()).doesNotContainValue(60);
        assertThat(unknown.admits("Sí, está abierto y el aforo actual es de 60 personas.")).isFalse();
        assertThat(unknown.admits("Está abierto; usa protector solar.")).isTrue();
        VisitFacts known = new VisitFacts(true, 6, 60, "low", null, null, false, null, "°C", null, false, null, null, null,
                List.of());
        assertThat(known.forModel()).containsEntry("aforo máximo permitido", 60);
        assertThat(known.admits("Conviene ir: el aforo actual es de 60.")).isFalse();
    }

    @Test
    void elCalorConHumedadSeAdvierteYElPeligrosoCambiaLaRespuesta() {
        VisitFacts warm = new VisitFacts(true, 4, 20, "low", null, null, false, 30.0, "°C", Level.HIGH, true, null, null, null,
                List.of());
        assertThat(warm.ruleAnswer()).isEqualTo("Sí, es un buen momento: la ocupación es baja (4 de 20 personas). "
                + "Ten en cuenta: hace calor (30 °C, acentuado por la humedad), hidrátate y haz pausas.");
        assertThat(warm.admits("Puedes ir, pero hace calor y hay humedad.")).isTrue();
        VisitFacts danger = new VisitFacts(true, 4, 20, "low", null, null, false, 41.0, "°C", Level.VERY_HIGH, false, null, null,
                null, List.of());
        assertThat(danger.ruleAnswer()).isEqualTo("Quizá convenga esperar: hay un calor peligroso (41 °C).");
    }
}
