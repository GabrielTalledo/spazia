package pe.edu.pucp.tesis.spazia.telemetry;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** CP-08: el índice de calor sigue la referencia del NWS, el IUV decide con su escala y la ocupación alta sube un escalón (FE-40). */
class ComfortIndexTest {

    @Test
    void heatIndexMatchesNwsReference() {
        // 90 °F (32,2 °C) con 70 % de humedad: la tabla del NWS da 106 °F (41,1 °C).
        assertEquals(41.1, ComfortIndex.heatIndexCelsius(32.2, 70), 0.6);
    }

    @Test
    void uvDecidesAndHighOccupancyRaisesOneStep() {
        var base = ComfortIndex.compute(9.0, 20.0, 50.0, null);
        assertEquals(ComfortIndex.Level.VERY_HIGH, base.level());
        assertEquals("uv", base.determinedBy());
        var raised = ComfortIndex.compute(4.0, 20.0, 50.0, "high");
        assertEquals(ComfortIndex.Level.HIGH, raised.level());
        assertTrue(raised.occupancyStep());
        assertNull(ComfortIndex.compute(null, null, null, null).level());
    }
}
