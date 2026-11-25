package pe.edu.pucp.tesis.spazia;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

/** Punto de entrada del núcleo: una sola aplicación sin estado con módulos verificados (D-02). */
@SpringBootApplication
@ConfigurationPropertiesScan
public class SpaziaApplication {

  public static void main(String[] args) {
    SpringApplication.run(SpaziaApplication.class, args);
  }
}
