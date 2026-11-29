package pe.edu.pucp.tesis.spazia.assistant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.util.List;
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
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import pe.edu.pucp.tesis.spazia.shared.Actor;

/** createAssistantDraft (SPEC-028 R9, R10, INV-09): con la IA apagada, plantilla fija, sin llamadas al modelo y sin notificaciones. */
@SpringBootTest(properties = "spazia.assistant.provider=scripted")
@ActiveProfiles("test")
@AutoConfigureMockMvc
class AssistantDraftTest {

    @Autowired
    MockMvc mvc;
    @Autowired
    JdbcClient jdbc;

    @Test
    @DisplayName("R10: IA apagada → 201 assisted=false, 0 ai_call, 1 aviso draft y 0 notificaciones; el usuario recibe 403")
    void withoutAiTheTemplateIsUsedAndNothingIsSent() throws Exception {
        UUID space = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO space (space_id, name, slug, kind, capacity, opening_hours, color, public_data_enabled, status)
                VALUES (?, 'Cancha', ?, 'court', 10, '{}'::jsonb, '#112233', false, 'active')""")
                .params(space, space.toString().replace("-", "").substring(0, 10)).update();
        UUID admin = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO app_user (app_user_id, issuer, subject, email, display_name, avatar_color, role, status)
                VALUES (:id, 'test', :id::text, :mail, 'Persona', '#445566', 'admin', 'active')""")
                .param("id", admin).param("mail", admin + "@example.test").update();
        String body = "{\"kind\":\"closure\",\"fact\":{\"summary\":\"Cierre por calor de 12 a 15 h\"},\"audience\":\"space_users\"}";

        assertThat(draft(space, UUID.randomUUID(), "user", body).getStatus()).isEqualTo(403);
        jdbc.sql("UPDATE feature_switch SET enabled = false WHERE switch_key = 'ai'").update();
        try {
            Thread.sleep(5100);
            MockHttpServletResponse created = draft(space, admin, "admin", body);

            assertThat(created.getStatus()).isEqualTo(201);
            assertThat(created.getContentAsString()).contains("\"assisted\":false", "\"sent\":false", "\"status\":\"draft\"",
                    "Cierre por calor");
            assertThat(count("SELECT count(*) FROM ai_call WHERE app_user_id = ?", admin)).isZero();
            assertThat(count("SELECT count(*) FROM notice WHERE space_id = ? AND status = 'draft' AND origin = 'assistant'", space))
                    .isOne();
            assertThat(count("SELECT count(*) FROM notification WHERE space_id = ?", space)).isZero();
        } finally {
            jdbc.sql("UPDATE feature_switch SET enabled = true WHERE switch_key = 'ai'").update();
            // La caché de interruptores dura hasta 5 s; las demás pruebas comparten el contexto.
            Thread.sleep(5100);
        }
    }

    @Test
    @DisplayName("SPEC-021 R4, R5: un rango de 32 días → 400 en la fecha de fin; un cierre que no es del espacio → 404, sin borrador")
    void theSingleReaderRejectsLongRangesAndForeignClosures() throws Exception {
        UUID space = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO space (space_id, name, slug, kind, capacity, opening_hours, color, public_data_enabled, status)
                VALUES (?, 'Cancha', ?, 'court', 10, '{}'::jsonb, '#112233', false, 'active')""")
                .params(space, space.toString().replace("-", "").substring(0, 10)).update();
        UUID admin = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO app_user (app_user_id, issuer, subject, email, display_name, avatar_color, role, status)
                VALUES (:id, 'test', :id::text, :mail, 'Persona', '#445566', 'admin', 'active')""")
                .param("id", admin).param("mail", admin + "@example.test").update();
        String longRange = "{\"kind\":\"info\",\"fact\":{\"summary\":\"Mantenimiento\",\"starts_at\":\"2030-01-01T00:00:00Z\","
                + "\"ends_at\":\"2030-02-02T00:00:00Z\"},\"audience\":\"reservation_range\"}";
        String foreignClosure = "{\"kind\":\"closure\",\"fact\":{\"summary\":\"Cierre\",\"closure_id\":\"" + UUID.randomUUID()
                + "\"},\"audience\":\"space_users\"}";

        MockHttpServletResponse tooLong = draft(space, admin, "admin", longRange);
        MockHttpServletResponse missing = draft(space, admin, "admin", foreignClosure);

        assertThat(tooLong.getStatus()).isEqualTo(400);
        assertThat(tooLong.getContentAsString()).contains("\"field\":\"fact.ends_at\"", "31 días");
        assertThat(missing.getStatus()).isEqualTo(404);
        assertThat(missing.getContentAsString()).contains("\"field\":\"fact.closure_id\"");
        assertThat(count("SELECT count(*) FROM notice WHERE space_id = ?", space)).isZero();
    }

    private MockHttpServletResponse draft(UUID space, UUID user, String role, String body) throws Exception {
        return mvc.perform(post("/api/v1/spaces/{s}/assistant/drafts", space).with(authentication(new UsernamePasswordAuthenticationToken(
                new Actor(user, role), null, List.of(new SimpleGrantedAuthority("ROLE_" + role)))))
                .header("Origin", "http://localhost:5173").header("X-CSRF-Token", "t").contentType(MediaType.APPLICATION_JSON)
                .content(body)).andReturn().getResponse();
    }

    private long count(String sql, UUID id) {
        return jdbc.sql(sql).param(id).query(Long.class).single();
    }
}
