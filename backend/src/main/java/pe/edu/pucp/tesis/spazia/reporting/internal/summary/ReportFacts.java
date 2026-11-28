package pe.edu.pucp.tesis.spazia.reporting.internal.summary;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import org.springframework.stereotype.Component;
import pe.edu.pucp.tesis.spazia.reporting.Fact;
import pe.edu.pucp.tesis.spazia.reporting.internal.reports.ReportContent;
import pe.edu.pucp.tesis.spazia.reporting.internal.reports.ReportStore;

/**
 * Hechos deterministas de un reporte y su hash de contenido (FE-115, DLT-019, SPEC-020 §2.2): se recalculan con el mismo servicio que
 * dibuja el reporte, se ordenan por identificador y se serializan en JSON canónico (RFC 8785) antes de aplicar SHA-256. Un mismo
 * reporte sin cambios da siempre el mismo hash; con él se reutiliza la narración y se detecta un resumen desactualizado.
 */
@Component
public class ReportFacts {

    /** Máximo de hechos que se entregan a la narración [SUPUESTO de SPEC-020]. */
    static final int MAX_FACTS = 60;

    /** Hechos ordenados por identificador y su hash en hexadecimal minúsculo. */
    public record Snapshot(List<Fact> facts, String hash) {
    }

    private final ReportContent content;

    ReportFacts(ReportContent content) {
        this.content = content;
    }

    public Snapshot of(ReportStore.Report report) {
        ReportContent.Document doc = content.build(report);
        List<Fact> facts = new ArrayList<>();
        facts.add(new Fact("period", "Periodo del reporte", null, null, doc.from() + " a " + doc.to()));
        for (ReportContent.Section s : doc.sections()) {
            int n = 0;
            for (Object[] row : s.rows()) {
                String id = s.key() + "." + n++;
                String label = s.title() + ": " + row[0];
                if (row[1] instanceof Number v) {
                    facts.add(new Fact(id, label, BigDecimal.valueOf(v.doubleValue()).setScale(2, RoundingMode.HALF_UP), (String) row[2], null));
                }
                if (row[3] instanceof String detail) {
                    facts.add(new Fact(id + ".detail", label + " (detalle)", null, null, detail));
                }
            }
        }
        List<Fact> ordered = facts.stream().limit(MAX_FACTS).sorted(Comparator.comparing(Fact::factId)).toList();
        return new Snapshot(ordered, sha256(canonical(ordered)));
    }

    /** JSON canónico RFC 8785: claves en orden, sin espacios, números sin ceros sobrantes y cadenas con el escape mínimo. */
    static String canonical(List<Fact> facts) {
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < facts.size(); i++) {
            Fact f = facts.get(i);
            if (i > 0) {
                sb.append(',');
            }
            sb.append("{\"factId\":").append(quote(f.factId())).append(",\"label\":").append(quote(f.label()))
                    .append(",\"text\":").append(f.text() == null ? "null" : quote(f.text()))
                    .append(",\"unit\":").append(f.unit() == null ? "null" : quote(f.unit()))
                    .append(",\"value\":").append(f.value() == null ? "null" : number(f.value())).append('}');
        }
        return sb.append(']').toString();
    }

    private static String number(BigDecimal v) {
        BigDecimal n = v.stripTrailingZeros();
        return (n.signum() == 0 ? BigDecimal.ZERO : n).toPlainString();
    }

    private static String quote(String s) {
        StringBuilder sb = new StringBuilder("\"");
        for (char c : s.toCharArray()) {
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\b' -> sb.append("\\b");
                case '\f' -> sb.append("\\f");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> {
                    if (c < 0x20) {
                        sb.append("\\u%04x".formatted((int) c));
                    } else {
                        sb.append(c);
                    }
                }
            }
        }
        return sb.append('"').toString();
    }

    static String sha256(String text) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 no disponible", e);
        }
    }
}
