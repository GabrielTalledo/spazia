package pe.edu.pucp.tesis.spazia.occupancy.internal.quality;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** SPEC-024 R13 (FE-70): sospecha de deriva por caída de confianza o de la proporción de lecturas válidas. */
class DriftDetectorTest {

    private final DriftDetector detector = new DriftDetector(0.10, 0.80);

    @Test
    @DisplayName("R13: confianza 0,15 por debajo de la referencia da sospecha; 0,05 por debajo, no")
    void confidenceDrop() {
        var found = detector.detect(List.of(0.60, 0.70), 0.80, 0.95);
        assertThat(found).isPresent();
        assertThat(found.get().metric()).isEqualTo("confidence");
        assertThat(detector.detect(List.of(0.75, 0.75), 0.80, 0.95)).isEmpty();
    }

    @Test
    @DisplayName("R13: proporción ok bajo el umbral da sospecha aunque no haya referencia de confianza")
    void okRatio() {
        assertThat(detector.detect(List.of(), null, 0.5).get().metric()).isEqualTo("ok_ratio");
        assertThat(detector.detect(List.of(), null, null)).isEmpty();
    }
}
