package pe.edu.pucp.tesis.spazia.space.internal;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.AffineTransform;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Iterator;
import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageReadParam;
import javax.imageio.ImageReader;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.ImageInputStream;
import javax.imageio.stream.MemoryCacheImageOutputStream;

/**
 * Procesa las fotos subidas (D-22, ADR-0013): comprueba la firma del formato y el tope de píxeles contra bombas de descompresión,
 * aplica la orientación EXIF y recodifica en JPEG miniatura y medio. Al recodificar desde píxeles se pierde todo EXIF (INV-07, privacidad).
 */
final class ImageProcessor {

    static final long MAX_PIXELS = 25_000_000L;
    static final int THUMB_SIDE = 320;
    static final int MEDIUM_SIDE = 1280;
    private static final float QUALITY = 0.82f;

    /** Dimensiones declaradas en la cabecera, sin decodificar la imagen. */
    record Header(int width, int height) {
    }

    /** Resultado: dimensiones finales (ya orientadas) y las dos variantes en JPEG. */
    record Variants(int width, int height, byte[] thumb, byte[] medium) {
    }

    private ImageProcessor() {
    }

    /** Verdadero si los primeros bytes son la firma de {@code image/jpeg} o {@code image/png} según lo declarado. */
    static boolean signatureMatches(byte[] head, String contentType) {
        if ("image/jpeg".equals(contentType)) {
            return head.length >= 3 && (head[0] & 0xff) == 0xff && (head[1] & 0xff) == 0xd8 && (head[2] & 0xff) == 0xff;
        }
        if ("image/png".equals(contentType)) {
            byte[] png = {(byte) 0x89, 'P', 'N', 'G', 0x0d, 0x0a, 0x1a, 0x0a};
            if (head.length < png.length) {
                return false;
            }
            for (int i = 0; i < png.length; i++) {
                if (head[i] != png[i]) {
                    return false;
                }
            }
            return true;
        }
        return false;
    }

    /** Lee solo la cabecera; lanza {@link IOException} si no es una imagen decodificable. */
    static Header header(byte[] data) throws IOException {
        try (ImageInputStream in = ImageIO.createImageInputStream(new ByteArrayInputStream(data))) {
            ImageReader reader = readerFor(in);
            try {
                reader.setInput(in, true, true);
                return new Header(reader.getWidth(0), reader.getHeight(0));
            } finally {
                reader.dispose();
            }
        }
    }

    static Variants process(byte[] data) throws IOException {
        Header header = header(data);
        if ((long) header.width() * header.height() > MAX_PIXELS) {
            throw new IOException("La imagen supera el tope de píxeles");
        }
        BufferedImage source = decode(data, header);
        BufferedImage oriented = orient(source, exifOrientation(data));
        boolean swap = exifOrientation(data) >= 5;
        return new Variants(swap ? header.height() : header.width(), swap ? header.width() : header.height(), jpeg(scale(oriented, THUMB_SIDE)),
                jpeg(scale(oriented, MEDIUM_SIDE)));
    }

    private static ImageReader readerFor(ImageInputStream in) throws IOException {
        Iterator<ImageReader> readers = ImageIO.getImageReaders(in);
        if (!readers.hasNext()) {
            throw new IOException("Formato de imagen no reconocido");
        }
        return readers.next();
    }

    /** Decodifica con submuestreo para no cargar más de ~2 veces la variante media en memoria. */
    private static BufferedImage decode(byte[] data, Header h) throws IOException {
        try (ImageInputStream in = ImageIO.createImageInputStream(new ByteArrayInputStream(data))) {
            ImageReader reader = readerFor(in);
            try {
                reader.setInput(in, true, true);
                ImageReadParam param = reader.getDefaultReadParam();
                int step = Math.max(1, Math.max(h.width(), h.height()) / (MEDIUM_SIDE * 2));
                param.setSourceSubsampling(step, step, 0, 0);
                return reader.read(0, param);
            } finally {
                reader.dispose();
            }
        }
    }

    /** Orientación EXIF (1 a 8) de un JPEG; 1 si no hay o no es legible. */
    static int exifOrientation(byte[] d) {
        int i = 2;
        while (i + 4 < d.length && (d[0] & 0xff) == 0xff && (d[1] & 0xff) == 0xd8) {
            if ((d[i] & 0xff) != 0xff) {
                return 1;
            }
            int marker = d[i + 1] & 0xff;
            int len = ((d[i + 2] & 0xff) << 8) | (d[i + 3] & 0xff);
            if (marker == 0xe1 && i + 10 < d.length && d[i + 4] == 'E' && d[i + 5] == 'x' && d[i + 6] == 'i' && d[i + 7] == 'f') {
                return tiffOrientation(d, i + 10);
            }
            if (marker == 0xda || len < 2) {
                return 1;
            }
            i += 2 + len;
        }
        return 1;
    }

    private static int tiffOrientation(byte[] d, int tiff) {
        if (tiff + 8 > d.length) {
            return 1;
        }
        boolean le = d[tiff] == 'I';
        int ifd = tiff + (int) u32(d, tiff + 4, le);
        if (ifd < tiff || ifd + 2 > d.length) {
            return 1;
        }
        int entries = (int) u16(d, ifd, le);
        for (int e = 0; e < entries && ifd + 2 + e * 12 + 12 <= d.length; e++) {
            int at = ifd + 2 + e * 12;
            if (u16(d, at, le) == 0x0112) {
                int value = (int) u16(d, at + 8, le);
                return value >= 1 && value <= 8 ? value : 1;
            }
        }
        return 1;
    }

    private static long u16(byte[] d, int at, boolean le) {
        return le ? (d[at] & 0xff) | ((d[at + 1] & 0xff) << 8) : ((d[at] & 0xff) << 8) | (d[at + 1] & 0xff);
    }

    private static long u32(byte[] d, int at, boolean le) {
        return le ? u16(d, at, true) | (u16(d, at + 2, true) << 16) : (u16(d, at, false) << 16) | u16(d, at + 2, false);
    }

    /** Aplica la orientación EXIF sobre un lienzo RGB con fondo blanco (cubre también la transparencia del PNG). */
    static BufferedImage orient(BufferedImage src, int orientation) {
        int w = src.getWidth();
        int h = src.getHeight();
        AffineTransform t = switch (orientation) {
            case 2 -> new AffineTransform(-1, 0, 0, 1, w, 0);
            case 3 -> new AffineTransform(-1, 0, 0, -1, w, h);
            case 4 -> new AffineTransform(1, 0, 0, -1, 0, h);
            case 5 -> new AffineTransform(0, 1, 1, 0, 0, 0);
            case 6 -> new AffineTransform(0, 1, -1, 0, h, 0);
            case 7 -> new AffineTransform(0, -1, -1, 0, h, w);
            case 8 -> new AffineTransform(0, -1, 1, 0, 0, w);
            default -> new AffineTransform();
        };
        boolean swap = orientation >= 5 && orientation <= 8;
        BufferedImage out = new BufferedImage(swap ? h : w, swap ? w : h, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = out.createGraphics();
        g.setColor(Color.WHITE);
        g.fillRect(0, 0, out.getWidth(), out.getHeight());
        g.drawImage(src, t, null);
        g.dispose();
        return out;
    }

    /** Reduce hasta que el lado mayor mide {@code side} (sin ampliar), con mitades sucesivas para conservar nitidez. */
    static BufferedImage scale(BufferedImage src, int side) {
        int longest = Math.max(src.getWidth(), src.getHeight());
        if (longest <= side) {
            return src;
        }
        double ratio = (double) side / longest;
        int tw = Math.max(1, (int) Math.round(src.getWidth() * ratio));
        int th = Math.max(1, (int) Math.round(src.getHeight() * ratio));
        BufferedImage cur = src;
        while (cur.getWidth() / 2 >= tw && cur.getHeight() / 2 >= th) {
            cur = draw(cur, cur.getWidth() / 2, cur.getHeight() / 2);
        }
        return draw(cur, tw, th);
    }

    private static BufferedImage draw(BufferedImage src, int w, int h) {
        BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = out.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
        g.drawImage(src, 0, 0, w, h, null);
        g.dispose();
        return out;
    }

    private static byte[] jpeg(BufferedImage image) throws IOException {
        ImageWriter writer = ImageIO.getImageWritersByFormatName("jpeg").next();
        try {
            ImageWriteParam param = writer.getDefaultWriteParam();
            param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
            param.setCompressionQuality(QUALITY);
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            try (MemoryCacheImageOutputStream out = new MemoryCacheImageOutputStream(bytes)) {
                writer.setOutput(out);
                writer.write(null, new IIOImage(image, null, null), param);
            }
            return bytes.toByteArray();
        } finally {
            writer.dispose();
        }
    }
}
