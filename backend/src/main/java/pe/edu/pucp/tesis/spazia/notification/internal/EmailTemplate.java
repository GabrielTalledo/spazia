package pe.edu.pucp.tesis.spazia.notification.internal;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Plantilla del correo de avisos (D-17, RF-13, INV-10): HTML con tablas y estilos en línea (sin JS ni imágenes remotas, 600 px, modo
 * claro con contraste AA, colores de los tokens del frontend) y alternativa en texto plano. Solo lleva el conteo y títulos genéricos
 * del aviso, sin identificadores ni datos personales; el detalle se lee en la plataforma.
 */
final class EmailTemplate {

    /** Partes del correo ya compuestas. */
    record Rendered(String subject, String html, String text) {
    }

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String ACCENT = "#1f5fbf";
    private static final String FG = "#16181d";
    private static final String FG_MUTED = "#4a515b";
    private static final String FONT = "'Public Sans',-apple-system,'Segoe UI',Roboto,Helvetica,Arial,sans-serif";

    private EmailTemplate() {
    }

    /** Compone asunto, HTML y texto para {@code payloads} (uno por aviso) con el enlace de la plataforma. */
    static Rendered render(List<String> payloads, String link) {
        int count = payloads.size();
        String subject = count == 1 ? "Spazia: tienes un aviso nuevo" : "Spazia: tienes " + count + " avisos nuevos";
        Map<String, Integer> summary = summarize(payloads);
        String headline = count == 1 ? "Tienes 1 aviso nuevo" : "Tienes " + count + " avisos nuevos";
        return new Rendered(subject, html(headline, summary, link), text(headline, summary, link));
    }

    /** Variante de envío: añade modo oscuro, preferencias y, en los tipos opcionales, la baja (R13, R17). */
    static Rendered render(List<String> payloads, String link, String preferences, Optional<String> unsubscribe) {
        Rendered base = render(payloads, link);
        String footer = "<p style=\"text-align:center;font-size:12px\"><a href=\"" + esc(safeHref(preferences))
                + "\" style=\"color:" + ACCENT + "\">Gestionar mis preferencias</a>"
                + unsubscribe.map(u -> " · <a href=\"" + esc(safeHref(u)) + "\" style=\"color:" + ACCENT
                        + "\">Dejar de recibir este tipo de correo</a>").orElse("") + "</p>";
        String dark = "<meta name=\"color-scheme\" content=\"light dark\"><style>@media (prefers-color-scheme: dark){"
                + "body,table{background:#0f1419 !important}h1,p,td{color:#f3f4f6 !important}a{color:#9cc2ff}}</style>";
        String html = base.html().replace("<meta name=\"color-scheme\" content=\"light\">", dark)
                .replace("</body>", footer + "</body>");
        String text = base.text() + "Gestionar mis preferencias: " + preferences + '\n'
                + unsubscribe.map(u -> "Dejar de recibir este tipo de correo: " + u + '\n').orElse("");
        return new Rendered(base.subject(), html, text);
    }

    /** Agrupa títulos iguales conservando el orden de aparición; un aviso sin título legible cuenta como «Aviso nuevo». */
    private static Map<String, Integer> summarize(List<String> payloads) {
        Map<String, Integer> out = new LinkedHashMap<>();
        for (String p : payloads) {
            String title = "Aviso nuevo";
            String detail = "";
            try {
                JsonNode t = p == null ? null : JSON.readTree(p).path("title");
                if (t != null && t.isString() && !t.asString().isBlank()) {
                    title = t.asString().strip();
                }
                if (p != null) {
                    detail = JSON.readTree(p).path("detail").asString("");
                }
            } catch (RuntimeException e) {
                title = "Aviso nuevo"; // carga ilegible: título genérico
            }
            out.merge(detail.isBlank() ? title : title + '\n' + detail, 1, Integer::sum);
        }
        return out;
    }

    private static String text(String headline, Map<String, Integer> summary, String link) {
        StringBuilder s = new StringBuilder("Spazia\n\n").append(headline).append(".\n\n");
        summary.forEach((title, n) -> s.append("- ").append(n > 1 ? n + " × " : "").append(title.replace("\n", "\n  ")).append('\n'));
        return s.append("\nVer avisos: ").append(link)
                .append("\n\nRecibes este correo porque aceptaste los avisos por correo. Puedes cambiarlo cuando quieras en las "
                        + "preferencias de avisos de la plataforma: ").append(link).append('\n').toString();
    }

    private static String html(String headline, Map<String, Integer> summary, String link) {
        String href = safeHref(link);
        List<String> rows = new ArrayList<>();
        summary.forEach((title, n) -> rows.add("<tr><td style=\"padding:10px 14px;border-bottom:1px solid #e3e6ea;font-size:15px;color:" + FG
                + ";font-family:" + FONT + "\">" + esc(title).replace("\n", "<br>") + "</td><td align=\"right\" style=\"padding:10px 14px;border-bottom:1px solid "
                + "#e3e6ea;font-size:15px;font-weight:700;color:" + countColor(title) + ";font-family:" + FONT + "\">" + n + "</td></tr>"));
        return "<!DOCTYPE html>\n<html lang=\"es\"><head><meta charset=\"utf-8\">"
                + "<meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">"
                + "<meta name=\"color-scheme\" content=\"light\"><title>Spazia · avisos nuevos</title></head>"
                + "<body style=\"margin:0;padding:0;background:#f4f5f7;\">"
                + "<div style=\"display:none;max-height:0;overflow:hidden;opacity:0;color:#f4f5f7;\">" + esc(headline)
                + " en Spazia. Revísalos en la plataforma.</div>"
                + "<table role=\"presentation\" width=\"100%\" cellpadding=\"0\" cellspacing=\"0\" border=\"0\" style=\"background:#f4f5f7;\">"
                + "<tr><td align=\"center\" style=\"padding:24px 12px;\">"
                + "<table role=\"presentation\" width=\"100%\" cellpadding=\"0\" cellspacing=\"0\" border=\"0\" "
                + "style=\"max-width:600px;width:100%;background:#ffffff;border:1px solid #e3e6ea;border-radius:12px;\">"
                + "<tr><td style=\"background:" + ACCENT + ";border-radius:12px 12px 0 0;padding:20px 28px;font-family:" + FONT
                + ";font-size:22px;font-weight:700;letter-spacing:.3px;color:#ffffff;\">Spazia</td></tr>"
                + "<tr><td style=\"padding:28px 28px 8px;font-family:" + FONT + ";\">"
                + "<h1 style=\"margin:0 0 8px;font-size:22px;line-height:1.3;color:" + FG + ";\">" + esc(headline) + "</h1>"
                + "<p style=\"margin:0;font-size:15px;line-height:1.5;color:" + FG_MUTED + ";\">Esto es lo que pasó mientras no estabas. "
                + "El detalle está en la plataforma.</p></td></tr>"
                + "<tr><td style=\"padding:16px 28px;\"><table role=\"presentation\" width=\"100%\" cellpadding=\"0\" cellspacing=\"0\" "
                + "border=\"0\" style=\"background:#f4f5f7;border-radius:8px;\">" + String.join("", rows) + "</table></td></tr>"
                + "<tr><td align=\"center\" style=\"padding:8px 28px 28px;\"><table role=\"presentation\" cellpadding=\"0\" cellspacing=\"0\" "
                + "border=\"0\"><tr><td align=\"center\" bgcolor=\"" + ACCENT + "\" style=\"border-radius:8px;\"><a href=\"" + esc(href)
                + "\" style=\"display:inline-block;padding:14px 32px;font-family:" + FONT
                + ";font-size:16px;font-weight:700;color:#ffffff;text-decoration:none;border-radius:8px;\">Ver avisos</a></td></tr></table>"
                + "<p style=\"margin:14px 0 0;font-family:" + FONT + ";font-size:13px;line-height:1.5;color:" + FG_MUTED
                + ";\">Si el botón no abre, copia este enlace: <a href=\"" + esc(href) + "\" style=\"color:" + ACCENT + ";\">" + esc(href)
                + "</a></p></td></tr>"
                + "<tr><td style=\"padding:20px 28px;border-top:1px solid #e3e6ea;font-family:" + FONT
                + ";font-size:12px;line-height:1.6;color:" + FG_MUTED + ";\">Recibes este correo porque aceptaste los avisos por correo. "
                + "Puedes cambiarlo cuando quieras en las preferencias de avisos de la plataforma.</td></tr>"
                + "</table></td></tr></table></body></html>\n";
    }

    /** Color del conteo según la severidad que menciona el título (tokens de estado del frontend, contraste AA sobre fondo claro). */
    private static String countColor(String title) {
        String t = title.toLowerCase();
        if (t.contains("alta")) {
            return "#af1f1b";
        }
        return t.contains("media") ? "#7a4a00" : ACCENT;
    }

    /** Solo enlaces http o https; cualquier otro esquema se descarta para que el botón no ejecute nada. */
    private static String safeHref(String link) {
        String l = link == null ? "" : link.strip();
        return l.startsWith("https://") || l.startsWith("http://") ? l : "#";
    }

    static String esc(String s) {
        StringBuilder b = new StringBuilder(s.length() + 8);
        for (char c : s.toCharArray()) {
            switch (c) {
                case '&' -> b.append("&amp;");
                case '<' -> b.append("&lt;");
                case '>' -> b.append("&gt;");
                case '"' -> b.append("&quot;");
                case '\'' -> b.append("&#39;");
                default -> b.append(c);
            }
        }
        return b.toString();
    }
}
