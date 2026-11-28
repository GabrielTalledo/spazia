package pe.edu.pucp.tesis.spazia.reporting.internal.exports;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.dhatim.fastexcel.Workbook;
import org.dhatim.fastexcel.Worksheet;

/**
 * Escritura de una tabla exportada en CSV (RFC 4180, UTF-8, coma y punto decimal) o en Excel con fastexcel (ADR-0015, FE-48). Una
 * celda nula queda vacía, nunca en cero (INV-03); los reales se escriben con sus decimales guardados, sin ruido de coma flotante.
 * Todo texto que empiece por {@code = + - @}, tabulador o retorno se antecede con un apóstrofo (SR-07) y en Excel va como cadena.
 */
public final class ExportWriter {

    /** Tabla con encabezados y filas; cada celda es texto, número o nulo. */
    public record Table(String sheet, List<String> headers, List<Object[]> rows) {
    }

    private ExportWriter() {
    }

    public static byte[] csv(Table t) {
        StringBuilder sb = new StringBuilder();
        line(sb, t.headers().toArray());
        t.rows().forEach(r -> line(sb, r));
        return sb.toString().getBytes(StandardCharsets.UTF_8);
    }

    private static void line(StringBuilder sb, Object[] cells) {
        for (int i = 0; i < cells.length; i++) {
            if (i > 0) {
                sb.append(',');
            }
            sb.append(escape(cells[i] instanceof Number ? text(cells[i]) : neutralize(text(cells[i]))));
        }
        sb.append("\r\n");
    }

    /** Antepone un apóstrofo a un texto que una hoja de cálculo evaluaría como fórmula (SR-07, R11). */
    public static String neutralize(String s) {
        return !s.isEmpty() && "=+-@\t\r".indexOf(s.charAt(0)) >= 0 ? "'" + s : s;
    }

    /** Texto de una celda: números sin notación científica; nulo, vacío. */
    public static String text(Object v) {
        if (v == null) {
            return "";
        }
        if (v instanceof Double || v instanceof Float) {
            return BigDecimal.valueOf(number(v).doubleValue()).stripTrailingZeros().toPlainString();
        }
        return v.toString();
    }

    private static String escape(String s) {
        boolean quote = s.contains(",") || s.contains("\"") || s.contains("\n") || s.contains("\r");
        return quote ? "\"" + s.replace("\"", "\"\"") + "\"" : s;
    }

    /** Número exacto de la celda: un {@code real} se pasa por su texto para no arrastrar decimales espurios. */
    static Number number(Object v) {
        return v instanceof Float f ? Double.valueOf(Float.toString(f)) : (Number) v;
    }

    public static byte[] xlsx(Table t) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        write(t, out);
        return out.toByteArray();
    }

    private static void write(Table t, OutputStream os) throws IOException {
        Workbook wb = new Workbook(os, "Spazia", "1.0");
        Worksheet ws = wb.newWorksheet(t.sheet());
        for (int c = 0; c < t.headers().size(); c++) {
            ws.value(0, c, neutralize(t.headers().get(c)));
        }
        for (int r = 0; r < t.rows().size(); r++) {
            Object[] row = t.rows().get(r);
            for (int c = 0; c < row.length; c++) {
                if (row[c] instanceof Number) {
                    ws.value(r + 1, c, number(row[c]));
                } else if (row[c] != null) {
                    ws.value(r + 1, c, neutralize(row[c].toString()));
                }
            }
        }
        wb.finish();
    }
}
