package pe.edu.pucp.tesis.spazia.devices.internal.instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import software.amazon.awssdk.auth.credentials.AwsSessionCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;

/** ADR-0024: firma de la URL del canal efímero y guarda del doble en memoria. */
class IotWebSocketUrlSignerTest {

    @Test
    @DisplayName("La URL se firma en la consulta para iotdevicegateway y el token va después de la firma")
    void presignsWithTokenLast() {
        var credentials = StaticCredentialsProvider.create(AwsSessionCredentials.create("id-de-prueba", "clave-de-prueba", "to/ken+="));
        var clock = Clock.fixed(Instant.parse("2026-11-28T12:00:00Z"), ZoneOffset.UTC);
        String url = new IotWebSocketUrlSigner("ejemplo-ats.iot.us-east-1.amazonaws.com", "us-east-1", credentials, clock).get().toString();
        assertThat(url).startsWith("wss://ejemplo-ats.iot.us-east-1.amazonaws.com/mqtt?")
                .contains("X-Amz-Algorithm=AWS4-HMAC-SHA256", "20261128%2Fus-east-1%2Fiotdevicegateway%2Faws4_request",
                        "X-Amz-SignedHeaders=host", "X-Amz-Signature=");
        assertThat(url.indexOf("X-Amz-Security-Token=to%2Fken%2B%3D")).isGreaterThan(url.indexOf("X-Amz-Signature="));
    }

    @Test
    @DisplayName("El núcleo no arranca con el canal en memoria en producción")
    void memoryIsRejectedInProduction() {
        assertThatThrownBy(() -> InstantConfig.requireNonProduction("prod", new String[0])).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> InstantConfig.requireNonProduction("local", new String[] {"prod"}))
                .isInstanceOf(IllegalStateException.class);
    }
}
