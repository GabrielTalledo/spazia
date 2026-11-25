package pe.edu.pucp.tesis.spazia.shared;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

/**
 * Filtro de origen activo con dos valores en rotación sobre la salud (SPEC-003 R16, INV-14): sin
 * cabecera o con un valor ajeno, 403; con el vigente o el anterior, 200. Los valores se generan al
 * vuelo y nunca se imprimen.
 */
@SpringBootTest
@AutoConfigureMockMvc
class OriginSecretEnabledTest {

  private static final String CURRENT = OriginSecretSupport.randomValue();
  private static final String PREVIOUS = OriginSecretSupport.randomValue();

  @DynamicPropertySource
  static void secrets(DynamicPropertyRegistry registry) {
    registry.add("spazia.security.origin-secret-enabled", () -> "true");
    registry.add("spazia.security.origin-secret", () -> CURRENT);
    registry.add("spazia.security.origin-secret-previous", () -> PREVIOUS);
  }

  @Autowired MockMvc mvc;

  @Test
  void healthRequiresCurrentOrPreviousOriginValue() throws Exception {
    assertThat(OriginSecretSupport.status(mvc, null)).isEqualTo(403);
    assertThat(OriginSecretSupport.status(mvc, OriginSecretSupport.randomValue())).isEqualTo(403);
    assertThat(OriginSecretSupport.status(mvc, "")).isEqualTo(403);
    assertThat(OriginSecretSupport.status(mvc, CURRENT)).isEqualTo(200);
    assertThat(OriginSecretSupport.status(mvc, PREVIOUS)).isEqualTo(200);
  }
}
