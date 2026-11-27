package pe.edu.pucp.tesis.spazia.notification.internal;

import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import pe.edu.pucp.tesis.spazia.notification.NotificationChannel;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.ssm.SsmClient;
import tools.jackson.databind.json.JsonMapper;

/**
 * Elige el adaptador de correo por configuración (RG-04, ADR-0016): {@code none} usa el doble en memoria y {@code resend} el proveedor
 * de partida. Cambiar a SES es otro adaptador, sin tocar el resto del módulo. La clave se lee de SSM por el nombre del parámetro.
 */
@Configuration
class EmailConfig {

    @Bean
    NotificationChannel emailChannel(@Value("${spazia.notification.email.provider:none}") String provider,
                                     @Value("${spazia.notification.email.from:}") String from,
                                     @Value("${spazia.notification.email.api-key-parameter:}") String parameter,
                                     @Value("${spazia.notification.email.endpoint:https://api.resend.com/emails}") String endpoint,
                                     @Value("${spazia.iot.region:us-east-1}") String region, JsonMapper json) {
        return switch (provider) {
            case "none" -> new InMemoryEmailChannel();
            case "resend" -> {
                if (from.isBlank() || parameter.isBlank()) {
                    throw new IllegalStateException("El correo con proveedor requiere remitente y nombre del parámetro de la clave");
                }
                HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
                yield new ResendEmailChannel(http, URI.create(endpoint), from, () -> ssmValue(region, parameter), json);
            }
            default -> throw new IllegalStateException("Proveedor de correo desconocido: " + provider);
        };
    }

    private static String ssmValue(String region, String parameter) {
        try (SsmClient ssm = SsmClient.builder().region(Region.of(region)).build()) {
            return ssm.getParameter(r -> r.name(parameter).withDecryption(true)).parameter().value();
        }
    }
}
