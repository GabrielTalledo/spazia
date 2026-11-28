package pe.edu.pucp.tesis.spazia.devices.internal.instant;

import java.util.OptionalInt;

/** Lectura mínima de la cabecera JPEG (SPEC-024 R8): firma {@code FFD8FF} y ancho del marcador SOF, sin decodificar la imagen. */
final class JpegInfo {

    private JpegInfo() {
    }

    static boolean isJpeg(byte[] b) {
        return b.length > 3 && (b[0] & 0xFF) == 0xFF && (b[1] & 0xFF) == 0xD8 && (b[2] & 0xFF) == 0xFF;
    }

    /** Ancho en píxeles del primer marcador SOF (C0..CF salvo C4, C8 y CC), o vacío si la cabecera no es legible. */
    static OptionalInt width(byte[] b) {
        if (!isJpeg(b)) {
            return OptionalInt.empty();
        }
        int i = 2;
        while (i + 9 < b.length) {
            if ((b[i] & 0xFF) != 0xFF) {
                return OptionalInt.empty();
            }
            int marker = b[i + 1] & 0xFF;
            int length = ((b[i + 2] & 0xFF) << 8) | (b[i + 3] & 0xFF);
            if (marker >= 0xC0 && marker <= 0xCF && marker != 0xC4 && marker != 0xC8 && marker != 0xCC) {
                return OptionalInt.of(((b[i + 7] & 0xFF) << 8) | (b[i + 8] & 0xFF));
            }
            i += 2 + length;
        }
        return OptionalInt.empty();
    }
}
