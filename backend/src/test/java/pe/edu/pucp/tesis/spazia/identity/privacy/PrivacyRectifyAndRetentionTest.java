package pe.edu.pucp.tesis.spazia.identity.privacy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import pe.edu.pucp.tesis.spazia.audit.SessionFixture;
import pe.edu.pucp.tesis.spazia.audit.SessionFixture.Person;

/** FE-94 (ARCO): rectificar el nombre propio con auditoría y consultar la política de retención por tipo de dato. */
@SpringBootTest
@AutoConfigureMockMvc
class PrivacyRectifyAndRetentionTest {

    @Autowired
    MockMvc mvc;
    @Autowired
    JdbcClient jdbc;

    @Test
    @DisplayName("FE-94: PATCH /me cambia mi nombre, lo audita sin el valor y rechaza nombres vacíos")
    void rectifyOwnName() throws Exception {
        Person me = SessionFixture.create(jdbc, "user");
        Cookie session = new Cookie("__Host-session", me.token());
        mvc.perform(patch("/api/v1/me").cookie(session).header("Origin", "http://localhost:5173").header("X-CSRF-Token", "t")
                .contentType(MediaType.APPLICATION_JSON).content("{\"display_name\":\"  Ana Torres \"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.display_name").value("Ana Torres"));
        assertThat(jdbc.sql("SELECT display_name FROM app_user WHERE app_user_id = ?").param(me.id()).query(String.class).single())
                .isEqualTo("Ana Torres");
        assertThat(jdbc.sql("SELECT count(*) FROM audit_log WHERE actor_id = ? AND action = 'identity.profile.rectified' AND detail::text NOT LIKE '%Ana%'")
                .param(me.id()).query(Integer.class).single()).isEqualTo(1);
        mvc.perform(patch("/api/v1/me").cookie(session).header("Origin", "http://localhost:5173").header("X-CSRF-Token", "t")
                .contentType(MediaType.APPLICATION_JSON).content("{\"display_name\":\"   \"}")).andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("FE-94: GET /privacy/retention lista los plazos del inventario y exige sesión")
    void retentionPolicyIsReadable() throws Exception {
        Person me = SessionFixture.create(jdbc, "user");
        mvc.perform(get("/api/v1/privacy/retention").cookie(new Cookie("__Host-session", me.token())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[?(@.data_type=='assistant_usage')].retention_days").value(90))
                .andExpect(jsonPath("$.items[?(@.data_type=='audit_log')].retention_days").value(365));
        mvc.perform(get("/api/v1/privacy/retention")).andExpect(status().isUnauthorized());
    }
}
