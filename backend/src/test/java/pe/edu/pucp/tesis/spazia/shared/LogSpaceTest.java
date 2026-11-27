package pe.edu.pucp.tesis.spazia.shared;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;

class LogSpaceTest {

    @Test
    void elEspacioQuedaEnElContextoYSeLimpiaAlCerrar() {
        UUID space = UUID.randomUUID();
        try (LogSpace ignored = LogSpace.open(space)) {
            assertThat(MDC.get("space_id")).isEqualTo(space.toString());
        }
        assertThat(MDC.get("space_id")).isNull();
    }

    @Test
    void sinEspacioNoTocaElContexto() {
        try (LogSpace ignored = LogSpace.open(null)) {
            assertThat(MDC.get("space_id")).isNull();
        }
    }
}
