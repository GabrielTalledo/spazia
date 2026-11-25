package pe.edu.pucp.tesis.spazia.shared;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;

/**
 * Filtro de origen activo sin valores configurados (vacíos o ausentes, MEDIA-3 de LOTE-F0-07): falla
 * cerrado y la salud responde 403 con o sin cabecera, también con una cabecera vacía (INV-14).
 */
@SpringBootTest(
    properties = {
      "spazia.security.origin-secret-enabled=true",
      "spazia.security.origin-secret=",
      "spazia.security.origin-secret-previous=   "
    })
@AutoConfigureMockMvc
class OriginSecretFailClosedTest {

  @Autowired MockMvc mvc;

  @Test
  void healthIsForbiddenWhenSecretIsMissing() throws Exception {
    assertThat(OriginSecretSupport.status(mvc, null)).isEqualTo(403);
    assertThat(OriginSecretSupport.status(mvc, "")).isEqualTo(403);
    assertThat(OriginSecretSupport.status(mvc, "   ")).isEqualTo(403);
    assertThat(OriginSecretSupport.status(mvc, OriginSecretEnabledTest.randomValue()))
        .isEqualTo(403);
  }
}
