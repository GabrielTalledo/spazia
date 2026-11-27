package pe.edu.pucp.tesis.spazia.recommendation.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import pe.edu.pucp.tesis.spazia.shared.Actor;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** FE-109: un texto con variables desconocidas se rechaza al guardar; uno válido se aplica en la respuesta sin desplegar. */
@SpringBootTest
@AutoConfigureMockMvc
class RecommendationTextsApiTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcClient jdbc;

    private static RequestPostProcessor admin(UUID user) {
        return authentication(new UsernamePasswordAuthenticationToken(new Actor(user, "admin"), null,
                List.of(new SimpleGrantedAuthority("ROLE_admin"))));
    }

    private UUID space() {
        UUID id = UUID.randomUUID();
        String day = "[[\"06:00\",\"22:00\"]]";
        jdbc.sql("""
                INSERT INTO space (space_id, name, slug, kind, capacity, opening_hours, color, public_data_enabled, status)
                VALUES (:s, 'Cancha', :slug, 'court', 40, CAST(:hours AS jsonb), '#112233', false, 'active')
                """).param("s", id).param("slug", id.toString().replace("-", "").substring(0, 10))
                .param("hours", "{\"mon\":%1$s,\"tue\":%1$s,\"wed\":%1$s,\"thu\":%1$s,\"fri\":%1$s,\"sat\":%1$s,\"sun\":%1$s}".formatted(day))
                .update();
        return id;
    }

    private MockHttpServletResponse save(UUID space, UUID user, String code, String text) throws Exception {
        String body = JSON.writeValueAsString(Map.of("items", List.of(Map.of("recommendation_code", code, "text", text))));
        return mvc.perform(put("/api/v1/spaces/{id}/recommendation-texts", space).with(admin(user)).header("Origin", "http://localhost:5173")
                .header("X-CSRF-Token", "t").contentType(MediaType.APPLICATION_JSON).content(body)).andReturn().getResponse();
    }

    @Test
    @DisplayName("FE-109: variable desconocida responde 400; un texto válido se aplica de inmediato y el dato ausente se muestra como «—»")
    void validatesAndAppliesTemplate() throws Exception {
        UUID space = space();
        UUID user = UUID.randomUUID();

        MockHttpServletResponse bad = save(space, user, "no_recent_data", "Viento de {viento} km/h.");
        assertThat(bad.getStatus()).isEqualTo(400);
        assertThat(bad.getContentAsString()).contains("{viento}");

        assertThat(save(space, user, "no_recent_data", "Sin lecturas recientes; IUV {iuv}.").getStatus()).isEqualTo(200);
        MockHttpServletResponse r = mvc.perform(get("/api/v1/spaces/{id}/recommendations", space).with(admin(user))).andReturn()
                .getResponse();
        assertThat(r.getStatus()).isEqualTo(200);
        JsonNode first = JSON.readTree(r.getContentAsString()).get(0);
        assertThat(first.path("code").asString()).isEqualTo("no_recent_data");
        assertThat(first.path("message").asString()).isEqualTo("Sin lecturas recientes; IUV —.");
    }
}
