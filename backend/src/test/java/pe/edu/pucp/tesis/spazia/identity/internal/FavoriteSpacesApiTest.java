package pe.edu.pucp.tesis.spazia.identity.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;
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

/** Favoritos propios: orden, tope de seis, duplicados y espacios visibles para la persona (SPEC-021 R1 y R2). */
@SpringBootTest
@AutoConfigureMockMvc
class FavoriteSpacesApiTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String PATH = "/api/v1/me/favorite-spaces";

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcClient jdbc;

    @Test
    @DisplayName("Favoritos: guarda en orden, rechaza siete y repetidos, y no admite espacios que la persona no ve")
    void ownFavorites() throws Exception {
        List<UUID> spaces = new ArrayList<>();
        for (int i = 0; i < 7; i++) {
            spaces.add(space("active"));
        }
        UUID archived = space("archived");
        RequestPostProcessor user = person("user");
        RequestPostProcessor other = person("user");

        MockHttpServletResponse saved = send(user, spaces.get(1), spaces.get(0));
        assertThat(saved.getStatus()).isEqualTo(200);
        assertThat(ids(saved)).containsExactly(spaces.get(1).toString(), spaces.get(0).toString());

        assertThat(code(send(user, spaces.toArray(UUID[]::new)))).isEqualTo("400 too_many_favorites");
        assertThat(code(send(user, spaces.get(2), spaces.get(2)))).isEqualTo("400 duplicate_space");
        assertThat(send(user, spaces.get(2), archived).getStatus()).isEqualTo(404);
        assertThat(send(person("operator"), spaces.get(2)).getStatus()).isEqualTo(403);

        assertThat(ids(read(user))).containsExactly(spaces.get(1).toString(), spaces.get(0).toString());
        assertThat(ids(read(other))).isEmpty();
        assertThat(mvc.perform(get(PATH)).andReturn().getResponse().getStatus()).isEqualTo(401);

        jdbc.sql("UPDATE space SET status = 'archived' WHERE space_id = ?").param(spaces.get(1)).update();
        assertThat(ids(read(user))).containsExactly(spaces.get(0).toString());
        assertThat(ids(send(user))).isEmpty();
    }

    private MockHttpServletResponse send(RequestPostProcessor who, UUID... spaces) throws Exception {
        String list = java.util.Arrays.stream(spaces).map(s -> "\"" + s + "\"").collect(Collectors.joining(","));
        return mvc.perform(put(PATH).header("Origin", "http://localhost:5173").header("X-CSRF-Token", "t")
                .contentType(MediaType.APPLICATION_JSON).content("{\"space_ids\":[" + list + "]}").with(who)).andReturn().getResponse();
    }

    private MockHttpServletResponse read(RequestPostProcessor who) throws Exception {
        return mvc.perform(get(PATH).with(who)).andReturn().getResponse();
    }

    private static List<String> ids(MockHttpServletResponse r) throws Exception {
        List<String> out = new ArrayList<>();
        for (JsonNode item : JSON.readTree(r.getContentAsString()).path("items")) {
            out.add(item.path("space_id").asString());
        }
        return out;
    }

    private static String code(MockHttpServletResponse r) throws Exception {
        return r.getStatus() + " " + JSON.readTree(r.getContentAsString()).path("code").asString();
    }

    private RequestPostProcessor person(String role) {
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO app_user (app_user_id, issuer, subject, email, display_name, avatar_color, role, status)
                VALUES (:id, 'test', :id::text, :mail, 'Persona', '#445566', :role, 'active')
                """).param("id", id).param("mail", id + "@example.test").param("role", role).update();
        return authentication(new UsernamePasswordAuthenticationToken(new Actor(id, role), null,
                List.of(new SimpleGrantedAuthority("ROLE_" + role))));
    }

    private UUID space(String status) {
        UUID id = UUID.randomUUID();
        String day = "[[\"06:00\",\"22:00\"]]";
        String hours = "{\"mon\":%1$s,\"tue\":%1$s,\"wed\":%1$s,\"thu\":%1$s,\"fri\":%1$s,\"sat\":%1$s,\"sun\":%1$s}".formatted(day);
        jdbc.sql("""
                INSERT INTO space (space_id, name, slug, kind, capacity, opening_hours, color, public_data_enabled, status)
                VALUES (:s, 'Parque', :slug, 'court', 40, CAST(:hours AS jsonb), '#112233', false, :status)
                """).param("s", id).param("slug", id.toString().replace("-", "").substring(0, 12)).param("hours", hours)
                .param("status", status).update();
        return id;
    }
}
