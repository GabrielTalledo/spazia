package pe.edu.pucp.tesis.spazia.reporting.internal.reports;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.openpdf.text.Document;
import org.openpdf.text.Font;
import org.openpdf.text.PageSize;
import org.openpdf.text.Paragraph;
import org.openpdf.text.Phrase;
import org.openpdf.text.pdf.PdfPCell;
import org.openpdf.text.pdf.PdfPTable;
import org.openpdf.text.pdf.PdfWriter;
import pe.edu.pucp.tesis.spazia.reporting.internal.exports.ExportWriter;

/**
 * Dibuja un reporte en PDF (OpenPDF), Excel o CSV (fastexcel y RFC 4180 de {@link ExportWriter}; ADR-0015). En PDF el valor ausente
 * se lee «sin dato»; en Excel y CSV la celda queda vacía, nunca en cero (INV-03).
 */
public final class ReportRenderer {

    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("d 'de' MMMM 'de' yyyy", Locale.forLanguageTag("es-PE"));
    private static final String NO_DATA = "sin dato";
    public static final String SUMMARY_TITLE = "Resumen";
    public static final String SUMMARY_LABEL = "Resumen redactado por el asistente; cada cifra se comprobó con los datos de este reporte.";

    private ReportRenderer() {
    }

    public static String contentType(String format) {
        return switch (format) {
            case "pdf" -> "application/pdf";
            case "xlsx" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
            default -> "text/csv; charset=utf-8";
        };
    }

    public static byte[] render(ReportContent.Document doc, String format) throws IOException {
        return switch (format) {
            case "pdf" -> pdf(doc);
            case "xlsx" -> ExportWriter.xlsx(flat(doc));
            case "csv" -> ExportWriter.csv(flat(doc));
            default -> throw new IllegalArgumentException("Formato de reporte desconocido: " + format);
        };
    }

    static String title(ReportContent.Document doc) {
        String kind = switch (doc.kind()) {
            case "daily" -> "Reporte diario";
            case "weekly" -> "Reporte semanal";
            case "monthly" -> "Reporte mensual";
            case "bulletin" -> "Boletín";
            default -> "Reporte";
        };
        return kind + " · " + doc.spaceName();
    }

    /** Todas las secciones en una tabla con la sección como primera columna (Excel de una hoja y CSV). */
    private static ExportWriter.Table flat(ReportContent.Document doc) {
        List<Object[]> rows = new ArrayList<>();
        for (String paragraph : doc.summary()) {
            rows.add(new Object[] {SUMMARY_TITLE, SUMMARY_LABEL, paragraph, null, null});
        }
        for (ReportContent.Section s : doc.sections()) {
            for (Object[] r : s.rows()) {
                rows.add(new Object[] {s.title(), r[0], r[1], r[2], r[3]});
            }
        }
        return new ExportWriter.Table("Reporte", List.of("Sección", "Indicador", "Valor del periodo", "Unidad", "Detalle"), rows);
    }

    private static byte[] pdf(ReportContent.Document doc) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        Document pdf = new Document(PageSize.A4, 40, 40, 48, 48);
        PdfWriter.getInstance(pdf, out);
        pdf.open();
        pdf.add(new Paragraph(title(doc), new Font(Font.HELVETICA, 16, Font.BOLD)));
        pdf.add(new Paragraph("Periodo: del " + DAY.format(doc.from()) + " al " + DAY.format(doc.to()), new Font(Font.HELVETICA, 10)));
        if (!doc.summary().isEmpty()) {
            Paragraph heading = new Paragraph(SUMMARY_TITLE, new Font(Font.HELVETICA, 12, Font.BOLD));
            heading.setSpacingBefore(14);
            heading.setSpacingAfter(4);
            pdf.add(heading);
            pdf.add(new Paragraph(SUMMARY_LABEL, new Font(Font.HELVETICA, 8, Font.ITALIC)));
            for (String paragraph : doc.summary()) {
                Paragraph p = new Paragraph(paragraph, new Font(Font.HELVETICA, 10));
                p.setSpacingBefore(4);
                pdf.add(p);
            }
        }
        for (ReportContent.Section s : doc.sections()) {
            Paragraph heading = new Paragraph(s.title(), new Font(Font.HELVETICA, 12, Font.BOLD));
            heading.setSpacingBefore(14);
            heading.setSpacingAfter(6);
            pdf.add(heading);
            if (s.rows().isEmpty()) {
                pdf.add(new Paragraph("No hay datos para esta sección en el periodo.", new Font(Font.HELVETICA, 10)));
                continue;
            }
            pdf.add(table(s));
        }
        pdf.close();
        return out.toByteArray();
    }

    private static PdfPTable table(ReportContent.Section s) {
        PdfPTable t = new PdfPTable(s.headers().size());
        t.setWidthPercentage(100);
        t.setHeaderRows(1);
        Font head = new Font(Font.HELVETICA, 9, Font.BOLD);
        Font body = new Font(Font.HELVETICA, 9);
        s.headers().forEach(h -> t.addCell(new PdfPCell(new Phrase(h, head))));
        for (Object[] r : s.rows()) {
            for (int c = 0; c < r.length; c++) {
                String text = r[c] == null ? (c == 1 ? NO_DATA : "") : ExportWriter.text(round(r[c]));
                t.addCell(new PdfPCell(new Phrase(text, body)));
            }
        }
        return t;
    }

    private static Object round(Object v) {
        return v instanceof Double d ? Math.round(d * 100.0) / 100.0 : v;
    }
}
