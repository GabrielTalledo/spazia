package pe.edu.pucp.tesis.spazia.integration.internal;

import java.net.InetAddress;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;

/**
 * Piezas del módulo que se eligen por configuración (SPEC-022 §2.1 F): resolución DNS del sistema, transporte con IP fijada y el
 * filtro de la clave sobre toda ruta (él elige {@code /api/public/**} ya decodificada), después de la cadena de seguridad
 * (cabeceras, correlación y CSRF).
 */
@Configuration
class IntegrationConfig {

    @Bean
    DestinationGuard.HostResolver hostResolver() {
        return InetAddress::getAllByName;
    }

    @Bean
    WebhookTransport webhookTransport(IntegrationSettings settings) {
        return new PinnedHttpsTransport(settings.requestWait());
    }

    @Bean
    FilterRegistrationBean<ApiKeyAuthenticationFilter> apiKeyFilterRegistration(ApiKeyAuthenticationFilter filter) {
        FilterRegistrationBean<ApiKeyAuthenticationFilter> reg = new FilterRegistrationBean<>(filter);
        reg.addUrlPatterns("/*");
        reg.setOrder(Ordered.LOWEST_PRECEDENCE - 10);
        return reg;
    }
}
