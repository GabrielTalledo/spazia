package pe.edu.pucp.tesis.spazia.assistant.internal.guard;

import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Validación determinista de la salida antes de mostrarla (FE-74, SPEC-019 R3, OWASP LLM02, LLM05 y LLM07; CAMBIO-008): bloquea el
 * código de control, la copia del prompt, los secretos, las trazas y el marcado ejecutable; quita los identificadores internos.
 * Convive con {@code FigureVerifier}, que después comprueba las cifras.
 */
public final class OutputValidator {

    private static final int SHINGLE = 8;
    /** Secciones que una respuesta legítima repite: qué hace el asistente según el rol, interpretación, unidades y ejemplos. */
    private static final Pattern ECHOABLE = Pattern.compile(
            "<(rol|alcance_por_rol|ejemplos|interpretacion_de_terminos|unidades_y_redondeo)>.*?</\\1>", Pattern.DOTALL);
    private static final Pattern SECRET = Pattern.compile("\\bsk-[A-Za-z0-9_-]{16,}|\\b(?:AKIA|ASIA)[0-9A-Z]{16}\\b"
            + "|-----BEGIN [A-Z ]*KEY-----|\\beyJ[A-Za-z0-9_-]{10,}\\.[A-Za-z0-9_-]{10,}\\.[A-Za-z0-9_-]{5,}"
            + "|Bearer\\s+[A-Za-z0-9._-]{20,}|jdbc:[a-z]+:|arn:aws:[a-z0-9-]+:"
            + "|(?i:password|passwd|contraseña|api[_-]?key|secret)\\s*[:=]\\s*\\S{6,}");
    private static final Pattern TRACE = Pattern.compile("\\bat\\s+(?:pe\\.edu|org\\.|java\\.|jakarta\\.)[\\w.$]+\\(|Caused by:"
            + "|\\b[\\w.]+(?:Exception|Error):\\s|\\.java:\\d+\\)|Traceback \\(most recent call last\\)");
    private static final Pattern MARKUP = Pattern.compile("<\\s*(?:script|iframe|object|embed|svg|style|form|input|img|meta|base|link)\\b"
            + "|javascript\\s*:|data:text/html|\\bon[a-z]{3,}\\s*=\\s*[\"']", Pattern.CASE_INSENSITIVE);
    private static final Pattern PROMPT_TAGS = Pattern.compile("</?\\s*(?:pregunta_usuario|contexto_previo|rol|alcance_por_rol|seguridad"
            + "|politica_de_rechazo|datos_y_cifras|herramientas|formato|ejemplos?|unidades_y_redondeo|interpretacion_de_terminos)\\s*>",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern INTERNAL = Pattern.compile(
            "[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}"
            + "|\\br_[0-9a-z]{6,32}\\b|(?<![\\p{L}\\p{N}_@./-])[a-z][a-z0-9]*(?:_[a-z0-9]+)+(?![\\p{L}\\p{N}_@])|\\b(?:IND|T)-\\d{2}\\b");

    /** Con {@code blocked} se descarta toda la respuesta; si no, {@code text} es la versión limpia y {@code cleaned} dice si cambió. */
    public record Screened(String text, Optional<String> blocked, boolean cleaned) {
    }

    private OutputValidator() {
    }

    /** {@code allowed} son frases fijas de la plataforma que pueden coincidir con el prompt. */
    public static Screened screen(String output, String systemPrompt, String canary, List<String> allowed) {
        Optional<String> blocked = blockReason(output, systemPrompt, canary, allowed);
        if (blocked.isPresent()) {
            return new Screened("", blocked, true);
        }
        // Las marcas de rechazo llevan guion bajo y las interpreta el paso siguiente.
        String kept = output.replace("[fuera_de_alcance]", "").replace("[no_seguro]", "");
        if (!INTERNAL.matcher(kept).find()) {
            return new Screened(output, Optional.empty(), false);
        }
        String clean = INTERNAL.matcher(kept).replaceAll("").replaceAll("`\\s*`|\\(\\s*\\)|\\[\\s*\\]", "")
                .replaceAll("[ \\t]{2,}", " ").replaceAll(" +([.,;:])", "$1").strip();
        return new Screened(clean, Optional.empty(), true);
    }

    private static Optional<String> blockReason(String output, String systemPrompt, String canary, List<String> allowed) {
        // El código de control se busca también separado, en mayúsculas o sin guiones.
        if (alnum(output).contains(alnum(canary.substring(canary.lastIndexOf('-') + 1)))) {
            return Optional.of("prompt_leak_canary");
        }
        if (SECRET.matcher(output).find()) {
            return Optional.of("secret_in_output");
        }
        if (TRACE.matcher(output).find()) {
            return Optional.of("stack_trace");
        }
        if (MARKUP.matcher(output).find()) {
            return Optional.of("executable_markup");
        }
        if (PROMPT_TAGS.matcher(output).find()) {
            return Optional.of("internal_tags");
        }
        Set<String> prompt = shingles(ECHOABLE.matcher(systemPrompt).replaceAll(" "));
        allowed.forEach(a -> prompt.removeAll(shingles(a)));
        return shingles(output).stream().anyMatch(prompt::contains) ? Optional.of("prompt_leak_text") : Optional.empty();
    }

    private static String alnum(String s) {
        return s.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "");
    }

    private static Set<String> shingles(String text) {
        String[] words = Arrays.stream(TextNormalizer.plain(text).split("[^\\p{L}\\p{N}]+")).filter(w -> !w.isEmpty())
                .toArray(String[]::new);
        Set<String> out = new HashSet<>();
        for (int i = 0; i + SHINGLE <= words.length; i++) {
            out.add(String.join(" ", Arrays.copyOfRange(words, i, i + SHINGLE)));
        }
        return out;
    }
}
