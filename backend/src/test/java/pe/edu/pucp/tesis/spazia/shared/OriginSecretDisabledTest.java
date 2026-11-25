package pe.edu.pucp.tesis.spazia.shared;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;

/**
 * Filtro de origen desactivado (entorno local, SPEC-003 R16): la salud no exige la cabecera. El
 * encendido en prod lo comprueba PV-07 (h) en F1.
 */
@SpringBootTest(properties = "spazia.security.origin-secret-enabled=false")
@AutoConfigureMockMvc
class OriginSecretDisabledTest {

  @Autowired MockMvc mvc;

  @Test
  void healthDoesNotRequireHeaderWhenDisabled() throws Exception {
    assertThat(OriginSecretSupport.status(mvc, null)).isEqualTo(200);
  }
}
