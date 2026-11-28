package pe.edu.pucp.tesis.spazia.integration.internal;

import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.UnknownHostException;
import java.util.List;
import java.util.Locale;
import org.springframework.stereotype.Component;

/**
 * Bloqueo SSRF de los destinos de webhook (SPEC-022 R14, ADR-0021): solo {@code https} en el puerto 443, sin credenciales en la URL,
 * y cada dirección resuelta debe ser pública (ni privada, de bucle, de enlace local, CGNAT, multidifusión, reservada ni de metadatos,
 * en IPv4 e IPv6). Devuelve la dirección validada para conectar a ella sin una segunda resolución (defensa ante el rebinding).
 */
@Component
class DestinationGuard {

    /** Resolución de nombres inyectable: en producción la del sistema; en las pruebas, una tabla fija. */
    interface HostResolver {
        InetAddress[] resolve(String host) throws UnknownHostException;
    }

    /** Destino aprobado: el nombre (para SNI y verificación del certificado), la dirección fijada y la ruta con consulta. */
    record Destination(String host, InetAddress address, String pathAndQuery) {
    }

    static final class Blocked extends Exception {
        Blocked(String reason) {
            super(reason, null, false, false);
        }
    }

    private static final List<Cidr> BLOCKED = List.of(
            cidr("0.0.0.0", 8), cidr("10.0.0.0", 8), cidr("100.64.0.0", 10), cidr("127.0.0.0", 8), cidr("169.254.0.0", 16),
            cidr("172.16.0.0", 12), cidr("192.0.0.0", 24), cidr("192.0.2.0", 24), cidr("192.88.99.0", 24),
            cidr("192.168.0.0", 16), cidr("198.18.0.0", 15), cidr("198.51.100.0", 24), cidr("203.0.113.0", 24),
            cidr("224.0.0.0", 4), cidr("240.0.0.0", 4), cidr("168.63.129.16", 32),
            cidr("::", 96), cidr("::ffff:0:0", 96), cidr("64:ff9b::", 96), cidr("64:ff9b:1::", 48),
            cidr("100::", 64), cidr("2001::", 23), cidr("2001:db8::", 32), cidr("2002::", 16), cidr("3fff::", 20),
            cidr("fc00::", 7), cidr("fe80::", 10), cidr("fec0::", 10), cidr("ff00::", 8));

    private final HostResolver resolver;

    DestinationGuard(HostResolver resolver) {
        this.resolver = resolver;
    }

    /** Valida la URL y resuelve su nombre; lanza {@link Blocked} si algo no cumple. */
    Destination check(String url) throws Blocked {
        URI uri;
        try {
            uri = new URI(url);
        } catch (URISyntaxException | NullPointerException e) {
            throw new Blocked("url");
        }
        if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getRawUserInfo() != null || uri.getHost() == null) {
            throw new Blocked("scheme");
        }
        if (uri.getPort() != -1 && uri.getPort() != 443) {
            throw new Blocked("port");
        }
        String host = uri.getHost().toLowerCase(Locale.ROOT);
        String bare = host.startsWith("[") ? host.substring(1, host.length() - 1) : host;
        // SNI, certificado y Host no admiten el punto final; se resuelve el nombre tal como se escribió.
        String name = bare.endsWith(".") ? bare.substring(0, bare.length() - 1) : bare;
        InetAddress[] all;
        try {
            all = resolver.resolve(bare);
        } catch (UnknownHostException e) {
            throw new Blocked("unresolved");
        }
        if (all == null || all.length == 0) {
            throw new Blocked("unresolved");
        }
        for (InetAddress a : all) {
            if (!isPublic(a)) {
                throw new Blocked("address");
            }
        }
        String path = uri.getRawPath() == null || uri.getRawPath().isEmpty() ? "/" : uri.getRawPath();
        return new Destination(name, all[0], uri.getRawQuery() == null ? path : path + "?" + uri.getRawQuery());
    }

    static boolean isPublic(InetAddress address) {
        byte[] raw = address.getAddress();
        if (address.isAnyLocalAddress() || address.isLoopbackAddress() || address.isLinkLocalAddress()
                || address.isSiteLocalAddress() || address.isMulticastAddress()) {
            return false;
        }
        return BLOCKED.stream().noneMatch(c -> c.contains(raw));
    }

    private record Cidr(byte[] network, int bits) {
        boolean contains(byte[] address) {
            if (address.length != network.length) {
                return false;
            }
            int full = bits / 8;
            for (int i = 0; i < full; i++) {
                if (address[i] != network[i]) {
                    return false;
                }
            }
            int rest = bits % 8;
            if (rest == 0) {
                return true;
            }
            int mask = (0xFF << (8 - rest)) & 0xFF;
            return (address[full] & mask) == (network[full] & mask);
        }
    }

    private static Cidr cidr(String literal, int bits) {
        try {
            InetAddress a = InetAddress.getByName(literal);
            byte[] raw = a instanceof Inet4Address || a instanceof Inet6Address ? a.getAddress() : null;
            // ::ffff:0:0 se normaliza a IPv4 en Java: se escribe a mano su forma de 16 bytes.
            if (literal.equals("::ffff:0:0")) {
                raw = new byte[16];
                raw[10] = (byte) 0xFF;
                raw[11] = (byte) 0xFF;
            }
            return new Cidr(raw, bits);
        } catch (UnknownHostException e) {
            throw new IllegalStateException(e);
        }
    }
}
