package pe.edu.pucp.tesis.spazia.shared;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import java.security.SecureRandom;
import java.util.HexFormat;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * Apoyo de las pruebas del filtro de origen (INV-14): consulta la salud y devuelve solo el estado,
 * para que ninguna aserción ni registro exponga el valor enviado en la cabecera.
 */
final class OriginSecretSupport {

  static final String HEADER = "X-Origin-Verify";

  private OriginSecretSupport() {}

  static int status(MockMvc mvc, String headerValue) throws Exception {
    MockHttpServletRequestBuilder req = get("/api/v1/health");
    if (headerValue != null) {
      req = req.header(HEADER, headerValue);
    }
    return mvc.perform(req).andReturn().getResponse().getStatus();
  }

  /** Valor aleatorio de 24 bytes en hexadecimal; se genera al vuelo y nunca se imprime. */
  static String randomValue() {
    byte[] bytes = new byte[24];
    new SecureRandom().nextBytes(bytes);
    return HexFormat.of().formatHex(bytes);
  }
}
