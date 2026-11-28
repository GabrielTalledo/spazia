package pe.edu.pucp.tesis.spazia.integration.internal;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Pattern;
import javax.net.ssl.SNIHostName;
import javax.net.ssl.SSLException;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Cliente HTTP/1.1 mínimo sobre TLS que conecta a la dirección ya validada (SPEC-022 R14): abre el socket a la IP fijada y negocia TLS
 * con el nombre original (SNI y verificación del certificado por nombre), así no hay segunda resolución DNS. Lee solo la línea de
 * estado; un 3xx es falla {@code redirect} sin seguirlo (R15). Cada intento tiene un plazo total que cierra el socket (R12): el
 * plazo por lectura no basta ante un receptor que gotea y la escritura no tiene ninguno.
 */
class PinnedHttpsTransport implements WebhookTransport {

    private static final Logger LOG = LoggerFactory.getLogger(PinnedHttpsTransport.class);
    private static final int MAX_STATUS_LINE = 512;
    private static final Pattern IPV4 = Pattern.compile("[0-9]{1,3}(\\.[0-9]{1,3}){3}");
    private static final ScheduledExecutorService DEADLINES = Executors.newSingleThreadScheduledExecutor(
            Thread.ofPlatform().daemon().name("webhook-deadline").factory());

    private final Duration limit;
    private final SSLSocketFactory tls;
    private final int port;

    PinnedHttpsTransport(Duration limit) {
        this(limit, (SSLSocketFactory) SSLSocketFactory.getDefault(), 443);
    }

    /** Para las pruebas: confianza y puerto de un receptor local. */
    PinnedHttpsTransport(Duration limit, SSLSocketFactory tls, int port) {
        this.limit = limit;
        this.tls = tls;
        this.port = port;
    }

    @Override
    public Outcome post(DestinationGuard.Destination destination, Map<String, String> headers, byte[] body) {
        int millis = (int) limit.toMillis();
        AtomicBoolean expired = new AtomicBoolean();
        Socket raw = new Socket();
        ScheduledFuture<?> deadline = DEADLINES.schedule(() -> {
            expired.set(true);
            close(raw);
        }, millis, TimeUnit.MILLISECONDS);
        try {
            raw.connect(new InetSocketAddress(destination.address(), port), millis);
            raw.setSoTimeout(millis);
            int status = exchange(raw, destination, headers, body);
            if (expired.get()) {
                return new Outcome(null, "timeout");
            }
            if (status >= 200 && status < 300) {
                return Outcome.ok(status);
            }
            return new Outcome(status, status >= 300 && status < 400 ? "redirect" : "http_status");
        } catch (IOException | IllegalArgumentException e) {
            if (expired.get() || e instanceof SocketTimeoutException) {
                return new Outcome(null, "timeout");
            }
            return new Outcome(null, e instanceof SSLException ? "tls" : "connection");
        } finally {
            deadline.cancel(false);
            close(raw);
        }
    }

    private int exchange(Socket raw, DestinationGuard.Destination destination, Map<String, String> headers, byte[] body)
            throws IOException {
        String host = destination.host();
        SSLSocket socket = (SSLSocket) tls.createSocket(raw, host, port, true);
        try {
            SSLParameters params = socket.getSSLParameters();
            params.setEndpointIdentificationAlgorithm("HTTPS");
            // SNI no admite direcciones literales; el certificado se verifica igual contra la dirección.
            if (!host.contains(":") && !IPV4.matcher(host).matches()) {
                params.setServerNames(List.of(new SNIHostName(host)));
            }
            socket.setSSLParameters(params);
            socket.startHandshake();
            write(socket.getOutputStream(), destination, headers, body);
            return readStatus(new BufferedInputStream(socket.getInputStream()));
        } finally {
            close(socket);
        }
    }

    /** Cierre sin efecto sobre el resultado: el estado ya se leyó o la falla ya está en camino. */
    private static void close(Socket socket) {
        try {
            socket.close();
        } catch (IOException e) {
            LOG.debug("No se pudo cerrar la conexión de un webhook: {}", e.getClass().getSimpleName());
        }
    }

    private static void write(OutputStream out, DestinationGuard.Destination d, Map<String, String> headers, byte[] body)
            throws IOException {
        StringBuilder head = new StringBuilder("POST ").append(d.pathAndQuery()).append(" HTTP/1.1\r\n");
        String host = d.host().contains(":") ? "[" + d.host() + "]" : d.host();
        head.append("Host: ").append(host).append("\r\n");
        headers.forEach((k, v) -> head.append(k).append(": ").append(v).append("\r\n"));
        head.append("Content-Length: ").append(body.length).append("\r\nConnection: close\r\n\r\n");
        out.write(head.toString().getBytes(StandardCharsets.US_ASCII));
        out.write(body);
        out.flush();
    }

    private static int readStatus(InputStream in) throws IOException {
        ByteArrayOutputStream line = new ByteArrayOutputStream();
        int b;
        while ((b = in.read()) != -1 && b != '\n' && line.size() < MAX_STATUS_LINE) {
            line.write(b);
        }
        String[] parts = line.toString(StandardCharsets.US_ASCII).trim().split(" ");
        if (parts.length < 2 || !parts[0].startsWith("HTTP/1.")) {
            throw new IOException("respuesta no HTTP");
        }
        try {
            return Integer.parseInt(parts[1]);
        } catch (NumberFormatException e) {
            throw new IOException("estado ilegible", e);
        }
    }
}
