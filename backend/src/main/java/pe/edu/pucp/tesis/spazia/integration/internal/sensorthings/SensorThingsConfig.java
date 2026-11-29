package pe.edu.pucp.tesis.spazia.integration.internal.sensorthings;

import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Registra la puerta de la fachada antes de la cadena de seguridad (orden -100): así el 404 del interruptor apagado y el 405 de un
 * método de escritura no dependen del CSRF ni de la clave (SPEC-030 R13, R14).
 */
@Configuration
class SensorThingsConfig {

    static final int GATE_ORDER = -110;

    @Bean
    FilterRegistrationBean<SensorThingsGate> sensorThingsGateRegistration(SensorThingsGate gate) {
        FilterRegistrationBean<SensorThingsGate> reg = new FilterRegistrationBean<>(gate);
        reg.addUrlPatterns("/*");
        reg.setOrder(GATE_ORDER);
        return reg;
    }
}
