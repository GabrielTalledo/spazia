package pe.edu.pucp.tesis.spazia.shared;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Comprueba que la reducción conserva mínimo, máximo y huecos dentro del tope (OC-02). */
class LttbTest {

    record P(long t, Double mean, Double min, Double max) {
    }

    @Test
    void conservaMinimoMaximoYHuecosDentroDelTope() {
        List<P> grid = new ArrayList<>();
        for (int i = 0; i < 730; i++) {
            double m = 20 + Math.sin(i / 7.0);
            grid.add(i >= 300 && i < 320 ? new P(i, null, null, null) : new P(i, m, m - 1, m + 1));
        }
        P lo = new P(111, 20.0, -50.0, 21.0);
        P hi = new P(555, 20.0, 19.0, 90.0);
        grid.set(111, lo);
        grid.set(555, hi);

        List<P> out = Lttb.reduceKeepingExtremes(grid, 500, P::t, P::mean, P::min, P::max);

        assertThat(out).hasSizeLessThanOrEqualTo(500).contains(lo, hi, grid.get(0), grid.get(729));
        assertThat(out).anyMatch(p -> p.mean() == null);
        assertThat(out).isSortedAccordingTo((a, b) -> Long.compare(a.t(), b.t()));
    }
}
