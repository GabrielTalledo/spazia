package pe.edu.pucp.tesis.spazia.shared.internal;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;

/**
 * LOTE-F4-08: el núcleo usa su propia sesión (SPEC-003) y no debe crear el usuario en memoria de
 * Spring Boot, cuya contraseña generada se escribía en los registros al arrancar.
 */
@SpringBootTest
class NoGeneratedUserTest {

  @Autowired ApplicationContext context;

  @Test
  void contextHasNoInMemoryUserNorUserDetailsService() {
    assertThat(context.getBeanNamesForType(InMemoryUserDetailsManager.class)).isEmpty();
    assertThat(context.getBeanNamesForType(UserDetailsService.class)).isEmpty();
  }
}
