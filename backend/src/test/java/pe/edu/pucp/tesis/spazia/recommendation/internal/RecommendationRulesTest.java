package pe.edu.pucp.tesis.spazia.recommendation.internal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

/** FE-72: las reglas de protección solar e hidratación emiten según los valores y nunca sobre un dato ausente. */
class RecommendationRulesTest {

    private static List<String> codes(Double uv, Double t) {
        return RecommendationRules.evaluate(uv, t, null).stream().map(RecommendationRules.Candidate::code).toList();
    }

    @Test
    void highUvAsksForFullProtection() {
        assertEquals(List.of("sunscreen", "sunglasses", "long_sleeves", "shade_break"), codes(9.0, 20.0));
        assertTrue(codes(2.0, 18.0).isEmpty());
    }

    @Test
    void missingValuesEmitNothingThatDependsOnThem() {
        assertTrue(codes(null, null).isEmpty());
        assertEquals(List.of("hydration"), codes(null, 29.0));
    }
}
