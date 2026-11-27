package pe.edu.pucp.tesis.spazia.identity.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.web.SecurityFilterChain;

/** La orden de sesiones de prueba (SD-11) arranca sin servidor web: no exige HttpSecurity y emite un archivo por rol. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = "spazia.identity.issue-test-sessions=true")
class TestSessionOrderNoWebTest {

    @TempDir
    static Path dir;

    @Autowired
    ApplicationContext context;

    @org.springframework.test.context.DynamicPropertySource
    static void dir(org.springframework.test.context.DynamicPropertyRegistry r) {
        r.add("spazia.identity.test-sessions-dir", () -> dir.toString());
    }

    @Test
    @DisplayName("Sin web: no hay cadena de seguridad y la orden emite las tres sesiones")
    void startsWithoutWeb() {
        assertThat(context.getBeanNamesForType(SecurityFilterChain.class)).isEmpty();
        assertThat(context.getBeanNamesForType(HttpSecurity.class)).isEmpty();
        assertThat(context.getBean(TestSessionOrder.class)).isNotNull();
        for (String role : new String[] {"user", "operator", "admin"}) {
            assertThat(Files.exists(dir.resolve(role + ".json"))).as(role).isTrue();
        }
    }
}
