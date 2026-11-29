package pe.edu.pucp.tesis.spazia;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.boot.security.autoconfigure.UserDetailsServiceAutoConfiguration;

/**
 * Punto de entrada del núcleo: una sola aplicación sin estado con módulos verificados (D-02). Sin el
 * usuario en memoria de Spring Boot: la sesión es propia (SPEC-003) y su contraseña generada salía en los registros.
 */
@SpringBootApplication(exclude = UserDetailsServiceAutoConfiguration.class)
@ConfigurationPropertiesScan
public class SpaziaApplication {

  public static void main(String[] args) {
    var context = SpringApplication.run(SpaziaApplication.class, args);
    // La orden de sesiones de prueba (SD-11) es de una sola pasada: cierra el contexto y termina el proceso con su código.
    if (context.getEnvironment().getProperty("spazia.identity.issue-test-sessions", Boolean.class, false)) {
      System.exit(SpringApplication.exit(context));
    }
  }
}
