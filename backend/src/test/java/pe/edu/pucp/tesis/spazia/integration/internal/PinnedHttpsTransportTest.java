package pe.edu.pucp.tesis.spazia.integration.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.time.Duration;
import java.util.Map;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLServerSocket;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.TrustManagerFactory;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Transporte con IP fijada contra un receptor TLS local (SPEC-022 R12, R14): el plazo total corta a quien gotea la respuesta y a
 * quien no lee el cuerpo, y un destino IPv6 literal se entrega. El certificado se genera en cada corrida.
 */
class PinnedHttpsTransportTest {

    private static final char[] PASS = "solo-pruebas".toCharArray();
    private static SSLContext context;

    @TempDir
    static Path dir;

    private interface Behaviour {
        void serve(SSLSocket socket) throws Exception;
    }

    @BeforeAll
    static void certificate() throws Exception {
        Path store = dir.resolve("receptor.p12");
        Process keytool = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "keytool").toString(),
                "-genkeypair", "-alias", "receptor", "-keyalg", "EC", "-dname", "CN=localhost", "-validity", "2",
                "-ext", "SAN=dns:localhost,ip:127.0.0.1,ip:::1", "-storetype", "PKCS12", "-keystore", store.toString(),
                "-storepass", new String(PASS)).redirectErrorStream(true).start();
        keytool.getInputStream().readAllBytes();
        assertThat(keytool.waitFor()).isZero();
        KeyStore keys = KeyStore.getInstance("PKCS12");
        try (InputStream in = Files.newInputStream(store)) {
            keys.load(in, PASS);
        }
        KeyManagerFactory km = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        km.init(keys, PASS);
        TrustManagerFactory tm = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        tm.init(keys);
        context = SSLContext.getInstance("TLS");
        context.init(km.getKeyManagers(), tm.getTrustManagers(), null);
    }

    private WebhookTransport.Outcome post(String ip, String host, byte[] body, Behaviour behaviour) throws Exception {
        InetAddress address = InetAddress.getByName(ip);
        try (SSLServerSocket server = (SSLServerSocket) context.getServerSocketFactory().createServerSocket()) {
            server.setReceiveBufferSize(4096);
            server.bind(new InetSocketAddress(address, 0));
            Thread receiver = Thread.ofPlatform().daemon().start(() -> {
                try (SSLSocket socket = (SSLSocket) server.accept()) {
                    behaviour.serve(socket);
                } catch (Exception e) {
                    // El emisor cierra la conexión al vencer su plazo: es lo esperado.
                }
            });
            WebhookTransport transport = new PinnedHttpsTransport(Duration.ofSeconds(1), context.getSocketFactory(),
                    server.getLocalPort());
            try {
                return assertTimeoutPreemptively(Duration.ofSeconds(8),
                        () -> transport.post(new DestinationGuard.Destination(host, address, "/hook"), Map.of(), body));
            } finally {
                receiver.interrupt();
            }
        }
    }

    private static void answer(SSLSocket socket) throws IOException {
        socket.getInputStream().read(new byte[2048]);
        socket.getOutputStream().write("HTTP/1.1 204 No Content\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
        socket.getOutputStream().flush();
    }

    @Test
    void totalDeadlineCutsAReceiverThatDripsItsAnswer() throws Exception {
        WebhookTransport.Outcome outcome = post("127.0.0.1", "localhost", new byte[8], socket -> {
            socket.getInputStream().read(new byte[2048]);
            OutputStream out = socket.getOutputStream();
            for (byte b : "HTTP/1.1 200 OK\r\n".repeat(4).getBytes(StandardCharsets.US_ASCII)) {
                out.write(b == '\n' ? ' ' : b);
                out.flush();
                Thread.sleep(300);
            }
        });
        assertThat(outcome.error()).isEqualTo("timeout");
    }

    @Test
    void totalDeadlineCutsAReceiverThatNeverReadsTheBody() throws Exception {
        WebhookTransport.Outcome outcome = post("127.0.0.1", "localhost", new byte[64 * 1024 * 1024], socket -> {
            socket.startHandshake();
            Thread.sleep(20_000);
        });
        assertThat(outcome.error()).isEqualTo("timeout");
    }

    @Test
    void literalIpv6DestinationIsDeliveredAndItsCertificateChecked() throws Exception {
        assertThat(post("::1", "::1", new byte[8], PinnedHttpsTransportTest::answer)).isEqualTo(WebhookTransport.Outcome.ok(204));
        assertThat(post("127.0.0.1", "otro.example.com", new byte[8], PinnedHttpsTransportTest::answer).error()).isEqualTo("tls");
    }
}
