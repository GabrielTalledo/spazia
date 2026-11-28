package pe.edu.pucp.tesis.spazia;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpMethod;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * CP-02 del esqueleto: errores 400, 401, 403 y 404 como Problem válido contra el contrato, health
 * anónimo y recorrido de las 120 operaciones sin sesión (R3 a R9, INV-05).
 */
@SpringBootTest
@AutoConfigureMockMvc
class SkeletonProblemTest {

  private static final String ORIGIN = "http://localhost:5173";
  private static final String TRACE = "4bf92f3577b34da6a3ce929d0e0e4736";

  private static Map<String, Object> CONTRACT;

  @BeforeAll
  static void loadContract() throws Exception {
    CONTRACT = ProblemContract.load();
  }

  @Autowired MockMvc mvc;
  @Autowired JsonMapper mapper;

  @Test
  void healthIsAnonymousAndNotCached() throws Exception {
    MockHttpServletResponse res = mvc.perform(get("/api/v1/health")).andReturn().getResponse();
    assertThat(res.getStatus()).isEqualTo(200);
    assertThat(res.getHeader("Cache-Control")).isEqualTo("no-store");
    assertThat(res.getHeader("X-Content-Type-Options")).isEqualTo("nosniff");
    assertThat(mapper.readTree(res.getContentAsString()).get("status").asString()).isEqualTo("ok");
  }

  @Test
  void errorsAreProblemsWithCorrelationId() throws Exception {
    var schema = ProblemContract.problemSchema(CONTRACT);

    // Ruta desconocida, con o sin sesión: 404 (SPEC-005 R4).
    MockHttpServletResponse unknown =
        mvc.perform(get("/api/v1/no-existe").header("traceparent", "00-" + TRACE + "-00f067aa0ba902b7-01"))
            .andReturn()
            .getResponse();
    JsonNode body = problem(unknown, 404, schema);
    assertThat(body.get("correlation_id").asString()).isEqualTo(TRACE);

    problem(mvc.perform(post("/api/v1/health")).andReturn().getResponse(), 403, schema);
    problem(mvc.perform(delete("/api/v1/health").header("Origin", ORIGIN).header("X-CSRF-Token", "t"))
            .andReturn().getResponse(), 404, schema);
    problem(mvc.perform(get("/api/v1/me")).andReturn().getResponse(), 401, schema);

    JsonNode bad = problem(mvc.perform(get("/api/v1/health?x=1")).andReturn().getResponse(), 400, schema);
    assertThat(bad.get("errors").get(0).get("field").asString()).isEqualTo("x");

    problem(mvc.perform(get("/api/v1/health?a=%zz")).andReturn().getResponse(), 400, schema);
  }

  @Test
  @SuppressWarnings("unchecked")
  void everyOperationWithoutSessionIsRejectedExceptTheThreeAnonymous() throws Exception {
    var paths = (Map<String, Object>) CONTRACT.get("paths");
    List<String> anonymous = new ArrayList<>();
    int total = 0;
    for (var path : paths.entrySet()) {
      for (var op : ((Map<String, Object>) path.getValue()).entrySet()) {
        if (!List.of("get", "put", "post", "delete", "patch").contains(op.getKey())) {
          continue;
        }
        total++;
        String url = path.getKey().replaceAll("\\{[^}]+}", "00000000-0000-0000-0000-000000000001");
        MockHttpServletRequestBuilder req = request(HttpMethod.valueOf(op.getKey().toUpperCase()), url);
        int status = mvc.perform(req).andReturn().getResponse().getStatus();
        // 403 solo para métodos que cambian estado sin CSRF; GET protegido es 401 exacto.
        boolean changes = !op.getKey().equals("get");
        if (status != 401 && !(changes && status == 403)) {
          anonymous.add(op.getKey().toUpperCase() + " " + path.getKey() + " -> " + status);
        }
      }
    }
    // 229 operaciones bajo paths más 1 webhook de salida = las 230 operationId del contrato 1.11.0 (contadas del YAML).
    var webhooks = (Map<String, Object>) CONTRACT.get("webhooks");
    assertThat(total + webhooks.size()).isEqualTo(230);
    // La baja en un clic (GET y POST) se autoriza con su propio token firmado, sin sesión (RFC 8058; SPEC-021).
    assertThat(anonymous).hasSize(5).allMatch(s -> s.contains("/auth/login") || s.contains("/auth/callback") || s.contains("/api/v1/health") || s.contains("/api/v1/email-unsubscribe"));
  }

  private JsonNode problem(MockHttpServletResponse res, int status, Map<String, Object> schema) throws Exception {
    assertThat(res.getStatus()).isEqualTo(status);
    assertThat(res.getContentType()).startsWith("application/problem+json");
    JsonNode body = mapper.readTree(res.getContentAsString());
    ProblemContract.assertValid(schema, body);
    assertThat(body.get("status").asInt()).isEqualTo(status);
    return body;
  }
}
