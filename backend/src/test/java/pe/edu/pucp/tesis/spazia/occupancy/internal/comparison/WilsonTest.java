package pe.edu.pucp.tesis.spazia.occupancy.internal.comparison;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** SPEC-028 R8 (FE-71): intervalo de Wilson al 95 % contra los valores de referencia de la especificación. */
class WilsonTest {

    @Test
    @DisplayName("8 de 10 da [0,490; 0,943] y 45 de 50 da [0,786; 0,957]")
    void matchesReference() {
        Wilson.Interval small = Wilson.of(8, 10);
        assertThat(small.low()).isCloseTo(0.4902, within(0.0001));
        assertThat(small.high()).isCloseTo(0.9433, within(0.0001));
        Wilson.Interval larger = Wilson.of(45, 50);
        assertThat(larger.low()).isCloseTo(0.7864, within(0.0001));
        assertThat(larger.high()).isCloseTo(0.9565, within(0.0001));
    }
}
