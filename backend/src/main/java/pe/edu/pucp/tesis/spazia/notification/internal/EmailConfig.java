package pe.edu.pucp.tesis.spazia.notification.internal;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import pe.edu.pucp.tesis.spazia.notification.internal.email.ClasspathEmailComposer;
import pe.edu.pucp.tesis.spazia.notification.internal.email.HmacUnsubscribeTokens;
import pe.edu.pucp.tesis.spazia.notification.internal.email.UnsubscribeTokens;
import software.amazon.awssdk.services.ssm.model.ParameterNotFoundException;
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

    @Bean
    ClasspathEmailComposer emailComposer(@Value("${spazia.security.allowed-origin:http://localhost:5173}") String origin) {
        return new ClasspathEmailComposer(origin);
    }

    /**
     * Claves de la baja en un clic (ADR-0020): con prefijo se leen de SSM {@code <prefijo>/<kid>}; sin prefijo (local y pruebas) se usa
     * una clave efímera generada al arrancar, de modo que no existe ninguna clave escrita en el repositorio.
     */
    @Bean
    UnsubscribeTokens unsubscribeTokens(@Value("${spazia.notification.email.unsubscribe.parameter-prefix:}") String prefix,
                                        @Value("${spazia.notification.email.unsubscribe.active-kid:local}") String activeKid,
                                        @Value("${spazia.iot.region:us-east-1}") String region, JsonMapper json) {
        if (prefix.isBlank()) {
            byte[] ephemeral = new byte[32];
            new SecureRandom().nextBytes(ephemeral);
            return new HmacUnsubscribeTokens(activeKid,
                    kid -> activeKid.equals(kid) ? Optional.of(ephemeral) : Optional.empty(), json);
        }
        Map<String, byte[]> cache = new ConcurrentHashMap<>();
        return new HmacUnsubscribeTokens(activeKid, kid -> Optional.ofNullable(cache.computeIfAbsent(kid, k -> {
            try {
                return ssmValue(region, prefix.replaceAll("/+$", "") + "/" + k).getBytes(StandardCharsets.UTF_8);
            } catch (ParameterNotFoundException e) {
                return null;
            }
        })), json);
    }

    private static String ssmValue(String region, String parameter) {
        try (SsmClient ssm = SsmClient.builder().region(Region.of(region)).build()) {
            return ssm.getParameter(r -> r.name(parameter).withDecryption(true)).parameter().value();
        }
    }
}
