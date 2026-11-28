package pe.edu.pucp.tesis.spazia.assistant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import pe.edu.pucp.tesis.spazia.shared.Actor;

/** Sin proveedor: modo sin IA con consultas guiadas y el resto de la plataforma igual (CP-36 en local, INV-09, SPEC-019 R9). */
@SpringBootTest(properties = "spazia.assistant.provider=none")
@ActiveProfiles("test")
@AutoConfigureMockMvc
class NoAiModeTest {

    @Autowired
    MockMvc mvc;
    @Autowired
    JdbcClient jdbc;

    @Test
    void unavailableProviderLeavesGuidedQueriesAndTheRestOfThePlatform() throws Exception {
        UUID user = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO app_user (app_user_id, issuer, subject, email, display_name, avatar_color, role, status)
                VALUES (:id, 'test', :id::text, :mail, 'Persona', '#445566', 'user', 'active')""")
                .param("id", user).param("mail", user + "@example.test").update();
        UUID space = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO space (space_id, name, slug, kind, capacity, opening_hours, color, public_data_enabled, status)
                VALUES (?, 'Cancha', ?, 'court', 10, CAST(? AS jsonb), '#112233', false, 'active')""")
                .params(space, space.toString().replace("-", "").substring(0, 10),
                        "{\"mon\":%1$s,\"tue\":%1$s,\"wed\":%1$s,\"thu\":%1$s,\"fri\":%1$s,\"sat\":%1$s,\"sun\":%1$s}"
                                .formatted("[[\"06:00\",\"22:00\"]]"))
                .update();

        String quota = call(get("/api/v1/assistant/quota"), user).getContentAsString();
        String created = call(post("/api/v1/assistant/conversations").contentType(MediaType.APPLICATION_JSON)
                .content("{\"space_id\":\"" + space + "\"}"), user).getContentAsString();
        String conversation = created.replaceAll(".*\"conversation_id\":\"([^\"]+)\".*", "$1");
        MockHttpServletResponse message = call(post("/api/v1/assistant/conversations/{c}/messages", conversation)
                .contentType(MediaType.APPLICATION_JSON).content("{\"content\":\"¿Hay sitio?\"}"), user);
        MockHttpServletResponse guided = call(post("/api/v1/assistant/guided-queries/recommendations")
                .contentType(MediaType.APPLICATION_JSON).content("{\"space_id\":\"" + space + "\"}"), user);

        assertThat(quota).contains("\"mode\":\"no_ai\"").contains("\"reason\":\"provider_unavailable\"");
        assertThat(message.getStatus()).isEqualTo(409);
        assertThat(message.getContentAsString()).contains("ai_unavailable");
        assertThat(guided.getStatus()).isEqualTo(200);
        assertThat(guided.getContentAsString()).contains("result_id");
        assertThat(call(get("/api/v1/assistant/guided-queries"), user).getContentAsString()).contains("current_conditions")
                .doesNotContain("summarize_variable");
        assertThat(call(get("/api/v1/spaces"), user).getStatus()).isEqualTo(200);
    }

    private MockHttpServletResponse call(MockHttpServletRequestBuilder request, UUID user) throws Exception {
        return mvc.perform(request.with(authentication(new UsernamePasswordAuthenticationToken(new Actor(user, "user"), null,
                List.of(new SimpleGrantedAuthority("ROLE_user"))))).header("Origin", "http://localhost:5173")
                .header("X-CSRF-Token", "t")).andReturn().getResponse();
    }
}
