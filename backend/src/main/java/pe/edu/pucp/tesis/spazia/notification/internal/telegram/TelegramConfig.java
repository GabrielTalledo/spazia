package pe.edu.pucp.tesis.spazia.notification.internal.telegram;

import java.net.http.HttpClient;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.ssm.SsmClient;
import tools.jackson.databind.json.JsonMapper;

/**
 * Cliente del bot (FE-37, AA-09, SPEC-026 R17): el token se lee de SSM por el nombre de parámetro configurado; sin nombre, el canal
 * queda no disponible y las alertas siguen por la plataforma y el correo.
 */
@Configuration
class TelegramConfig {

    @Bean
    TelegramBotApi telegramBotApi(@Value("${spazia.telegram.bot-token-secret:}") String parameter,
                                  @Value("${spazia.telegram.api-base:https://api.telegram.org}") String base,
                                  @Value("${spazia.iot.region:us-east-1}") String region, JsonMapper json) {
        HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
        return new HttpTelegramBotApi(http, base, () -> {
            try (SsmClient ssm = SsmClient.builder().region(Region.of(region)).build()) {
                return ssm.getParameter(r -> r.name(parameter).withDecryption(true)).parameter().value();
            }
        }, !parameter.isBlank(), json);
    }
}
