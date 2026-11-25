package pe.edu.pucp.tesis.support;

import org.springframework.boot.test.util.TestPropertyValues;
import org.springframework.context.ApplicationContextInitializer;
import org.springframework.context.ConfigurableApplicationContext;

/**
 * Da a cada contexto de Spring de las pruebas su propia base clonada de la plantilla migrada (X-21).
 * Se registra en META-INF/spring.factories de las pruebas, de modo que las pruebas de contexto no cambian.
 */
public class DatabaseContextInitializer implements ApplicationContextInitializer<ConfigurableApplicationContext> {

    @Override
    public void initialize(ConfigurableApplicationContext context) {
        TestDatabase.IsolatedDatabase db = TestDatabase.isolated();
        TestPropertyValues.of(
                        "spring.datasource.url=" + db.jdbcUrl(),
                        "spring.datasource.username=" + TestDatabase.APP_USER,
                        "spring.datasource.password=" + TestDatabase.APP_PASSWORD,
                        "spring.flyway.url=" + db.jdbcUrl(),
                        "spring.flyway.user=" + TestDatabase.OWNER_USER,
                        "spring.flyway.password=" + TestDatabase.OWNER_PASSWORD)
                .applyTo(context);
    }
}
