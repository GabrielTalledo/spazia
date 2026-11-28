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
import javax.net.ssl.SNIHostName;
import javax.net.ssl.SSLException;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

/**
 * Cliente HTTP/1.1 mínimo sobre TLS que conecta a la dirección ya validada (SPEC-022 R14): abre el socket a la IP fijada y negocia TLS
 * con el nombre original (SNI y verificación del certificado por nombre), así no hay segunda resolución DNS. Lee solo la línea de
 * estado; un 3xx es falla {@code redirect} sin seguirlo (R15).
 */
class PinnedHttpsTransport implements WebhookTransport {

    private static final int MAX_STATUS_LINE = 512;

    private final Duration limit;
    private final SSLSocketFactory tls;

    PinnedHttpsTransport(Duration limit) {
        this.limit = limit;
        this.tls = (SSLSocketFactory) SSLSocketFactory.getDefault();
    }

    @Override
    public Outcome post(DestinationGuard.Destination destination, Map<String, String> headers, byte[] body) {
        int millis = (int) limit.toMillis();
        try (Socket raw = new Socket()) {
            raw.connect(new InetSocketAddress(destination.address(), 443), millis);
            raw.setSoTimeout(millis);
            try (SSLSocket socket = (SSLSocket) tls.createSocket(raw, destination.host(), 443, true)) {
                SSLParameters params = socket.getSSLParameters();
                params.setEndpointIdentificationAlgorithm("HTTPS");
                params.setServerNames(List.of(new SNIHostName(destination.host())));
                socket.setSSLParameters(params);
                socket.startHandshake();
                write(socket.getOutputStream(), destination, headers, body);
                int status = readStatus(new BufferedInputStream(socket.getInputStream()));
                if (status >= 200 && status < 300) {
                    return Outcome.ok(status);
                }
                return new Outcome(status, status >= 300 && status < 400 ? "redirect" : "http_status");
            }
        } catch (SocketTimeoutException e) {
            return new Outcome(null, "timeout");
        } catch (SSLException e) {
            return new Outcome(null, "tls");
        } catch (IOException | IllegalArgumentException e) {
            return new Outcome(null, "connection");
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
