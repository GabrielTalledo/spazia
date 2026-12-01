package pe.edu.pucp.tesis.spazia.notification.internal.email;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Plantilla única de correo (R17): {@code layout} más un fragmento por tipo en {@code templates/email/}. {@code {{x}}} se escapa en HTML;
 * {@code {{{x}}}} inserta solo bloques que arma esta clase. Cabeceras de baja solo en los tipos opcionales (R13, RFC 8058).
 */
public class ClasspathEmailComposer implements EmailComposer {

    private static final Pattern VAR = Pattern.compile("[{][{]([{]?)([a-z_]+)[}][}][}]?");

    private final String origin;
    private final Map<String, String> cache = new ConcurrentHashMap<>();

    public ClasspathEmailComposer(String origin) {
        this.origin = origin.replaceAll("/+$", "");
    }

    /** Si existe una plantilla propia para el código. */
    public boolean has(String templateCode) {
        return ClasspathEmailComposer.class.getResource("/templates/email/" + templateCode + ".txt") != null;
    }

    @Override
    public ComposedEmail compose(EmailKind kind, String templateCode, Locale locale, Map<String, Object> model,
                                 Optional<String> unsubscribeToken) {
        Optional<String> token = kind.unsubscribable() ? unsubscribeToken : Optional.empty();
        String[] part = load(templateCode + ".txt").split("\n", 4);
        Map<String, String> v = new LinkedHashMap<>();
        v.put("title", text(model, "title", "Aviso de Spazia"));
        v.put("intro", part[1].substring("intro:".length()).strip());
        v.put("action", part[2].substring("action:".length()).strip());
        v.put("link", origin + path(model));
        v.put("preferences_link", origin + "/profile");
        v.put("subject", render(part[0].substring("subject:".length()).strip(), v, false));
        token.ifPresent(t -> v.put("unsubscribe_link", origin + "/email/unsubscribe?token=" + encode(t)));
        Map<String, String> html = new LinkedHashMap<>(v);
        html.put("rows", htmlRows(model));
        html.put("paragraphs", htmlParagraphs(model));
        html.put("content", render(load(templateCode + ".html"), html, true));
        html.put("unsubscribe", token.isPresent() ? render(load("unsubscribe.html"), v, true) : "");
        Map<String, String> plain = new LinkedHashMap<>(v);
        plain.put("rows", textRows(model));
        plain.put("paragraphs", String.join("\n\n", paragraphs(model)));
        plain.put("content", render(part[3], plain, false).strip());
        plain.put("unsubscribe", token.isPresent() ? render(load("unsubscribe.txt"), v, false) : "");
        return new ComposedEmail(v.get("subject"), render(load("layout.html"), html, true), render(load("layout.txt"), plain, false),
                token.map(this::headers).orElse(Map.of()));
    }

    /** Cabeceras de RFC 8058 para un token de baja. */
    public Map<String, String> headers(String token) {
        return Map.of("List-Unsubscribe", "<" + origin + "/api/v1/email-unsubscribe?token=" + encode(token) + ">",
                "List-Unsubscribe-Post", "List-Unsubscribe=One-Click");
    }

    private static String encode(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8);
    }

    /** Solo rutas relativas propias: un dato nunca cambia el destino del botón. */
    private static String path(Map<String, Object> model) {
        String p = text(model, "path", "/notificaciones");
        return p.startsWith("/") && !p.startsWith("//") ? p : "/notificaciones";
    }

    private static String text(Map<String, Object> model, String key, String fallback) {
        Object o = model.get(key);
        return o == null || o.toString().isBlank() ? fallback : o.toString();
    }

    private static List<List<?>> rows(Map<String, Object> model) {
        if (!(model.get("rows") instanceof List<?> list)) {
            return List.of();
        }
        return list.stream().<List<?>>map(r -> (List<?>) r)
                .filter(r -> r.size() == 2 && r.get(1) != null && !r.get(1).toString().isBlank()).toList();
    }

    private static List<String> paragraphs(Map<String, Object> model) {
        return model.get("paragraphs") instanceof List<?> l ? l.stream().map(String::valueOf).toList() : List.of();
    }

    private static String htmlRows(Map<String, Object> model) {
        StringBuilder b = new StringBuilder();
        for (List<?> r : rows(model)) {
            b.append("<tr><th scope=\"row\" align=\"left\" class=\"muted line\" style=\"padding:8px 12px 8px 0;")
                    .append("border-bottom:1px solid #d8dee9;color:#4b5565;font-weight:normal;vertical-align:top\">")
                    .append(escape(r.get(0).toString()))
                    .append("</th><td class=\"text line\" style=\"padding:8px 0;border-bottom:1px solid #d8dee9;color:#111827\">")
                    .append(escape(r.get(1).toString()).replace("\n", "<br>")).append("</td></tr>");
        }
        return b.isEmpty() ? "" : "<table role=\"presentation\" width=\"100%\" cellpadding=\"0\" cellspacing=\"0\" "
                + "style=\"margin:16px 0;border-collapse:collapse\">" + b + "</table>";
    }

    private static String htmlParagraphs(Map<String, Object> model) {
        StringBuilder b = new StringBuilder();
        paragraphs(model).forEach(p -> b.append("<p class=\"text\" style=\"margin:0 0 12px;color:#111827\">")
                .append(escape(p).replace("\n", "<br>")).append("</p>"));
        return b.toString();
    }

    private static String textRows(Map<String, Object> model) {
        StringBuilder b = new StringBuilder();
        rows(model).forEach(r -> b.append(r.get(0)).append(r.get(1).toString().contains("\n") ? ":\n" : ": ").append(r.get(1))
                .append('\n'));
        return b.toString();
    }

    private static String render(String template, Map<String, String> v, boolean html) {
        Matcher m = VAR.matcher(template);
        StringBuilder out = new StringBuilder();
        while (m.find()) {
            String value = v.getOrDefault(m.group(2), "");
            m.appendReplacement(out, Matcher.quoteReplacement(html && m.group(1).isEmpty() ? escape(value) : value));
        }
        m.appendTail(out);
        return out.toString();
    }

    public static String escape(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&#39;");
    }

    private String load(String name) {
        return cache.computeIfAbsent(name, n -> {
            try (InputStream in = ClasspathEmailComposer.class.getResourceAsStream("/templates/email/" + n)) {
                if (in == null) {
                    throw new IllegalArgumentException("Plantilla de correo inexistente: " + n);
                }
                return new String(in.readAllBytes(), StandardCharsets.UTF_8).replace("\r\n", "\n");
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        });
    }
}
