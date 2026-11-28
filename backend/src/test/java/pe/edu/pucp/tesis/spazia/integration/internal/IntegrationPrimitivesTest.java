package pe.edu.pucp.tesis.spazia.integration.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** Piezas sin base de SPEC-022: formato y hash de la clave (R1), firma (R11) y tabla de destinos bloqueados (R14). */
class IntegrationPrimitivesTest {

    @Test
    void keyHasPrefixAndOnlyItsSha256IsKept() {
        ApiKeys.Issued issued = ApiKeys.issue();
        assertThat(issued.key()).matches("^spz_[a-z0-9]{8}\\.[A-Za-z0-9_-]{43}$");
        assertThat(ApiKeys.prefixOf(issued.key())).isEqualTo(issued.prefix());
        assertThat(issued.hash()).hasSize(32);
        assertThat(ApiKeys.matches(issued.key(), issued.hash())).isTrue();
        assertThat(ApiKeys.matches(issued.key() + "x", issued.hash())).isFalse();
        assertThat(ApiKeys.prefixOf("spz_abc")).isNull();
    }

    @Test
    void receiverRecomputesSignatureAndAChangedByteFails() throws Exception {
        byte[] body = "{\"specversion\":\"1.0\"}".getBytes(StandardCharsets.UTF_8);
        String signature = WebhookSigner.sign("whsec_prueba", 1_790_000_000L, body);
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec("whsec_prueba".getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        mac.update("1790000000.".getBytes(StandardCharsets.UTF_8));
        String expected = "v1," + Base64.getEncoder().encodeToString(mac.doFinal(body));
        assertThat(signature).isEqualTo(expected);
        body[3] = 'X';
        assertThat(WebhookSigner.sign("whsec_prueba", 1_790_000_000L, body)).isNotEqualTo(expected);
    }

    @ParameterizedTest
    @CsvSource({"127.0.0.1,false", "10.1.2.3,false", "172.16.0.9,false", "192.168.1.1,false", "169.254.169.254,false",
            "100.64.0.1,false", "0.0.0.0,false", "::1,false", "fd00::1,false", "fe80::1,false", "::ffff:10.0.0.1,false",
            "93.184.216.34,true", "2606:4700::1111,true"})
    void blocksPrivateLoopbackAndMetadataRanges(String ip, boolean allowed) throws Exception {
        assertThat(DestinationGuard.isPublic(InetAddress.getByName(ip))).isEqualTo(allowed);
    }

    @Test
    void rejectsNonHttpsOtherPortsUserinfoAndPrivateResolution() throws Exception {
        DestinationGuard guard = new DestinationGuard(host -> !host.endsWith(".example.com") ? InetAddress.getAllByName(host)
                : new InetAddress[] {InetAddress.getByName("interno.example.com".equals(host) ? "10.0.0.5" : "93.184.216.34")});
        assertThatThrownBy(() -> guard.check("http://hooks.example.com/x")).isInstanceOf(DestinationGuard.Blocked.class);
        assertThatThrownBy(() -> guard.check("https://hooks.example.com:8443/x")).isInstanceOf(DestinationGuard.Blocked.class);
        assertThatThrownBy(() -> guard.check("https://u:p@hooks.example.com/x")).isInstanceOf(DestinationGuard.Blocked.class);
        assertThatThrownBy(() -> guard.check("https://interno.example.com/x")).isInstanceOf(DestinationGuard.Blocked.class);
        assertThatThrownBy(() -> guard.check("https://169.254.169.254/latest")).isInstanceOf(DestinationGuard.Blocked.class);
        assertThat(guard.check("https://hooks.example.com/x?a=1").address().getHostAddress()).isEqualTo("93.184.216.34");
    }
}
