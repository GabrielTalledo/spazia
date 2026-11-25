package pe.edu.pucp.tesis.spazia.devices.internal;

import java.security.SecureRandom;
import java.util.UUID;

/** Generador de UUID versión 7 (RFC 9562): los identificadores de órdenes viajan al nodo y exigen ese formato (envelope.v1). */
final class UuidV7 {

    private static final SecureRandom RANDOM = new SecureRandom();

    private UuidV7() {
    }

    static UUID next(long epochMillis) {
        long msb = (epochMillis << 16) | 0x7000L | (RANDOM.nextInt() & 0x0FFF);
        long lsb = (RANDOM.nextLong() & 0x3FFFFFFFFFFFFFFFL) | 0x8000000000000000L;
        return new UUID(msb, lsb);
    }
}
