package pe.edu.pucp.tesis.spazia;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

/** Punto de entrada del núcleo: una sola aplicación sin estado con módulos verificados (D-02). */
@SpringBootApplication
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
