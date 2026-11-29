package pe.edu.pucp.tesis.spazia.assistant.internal.guard;

import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Normalización de varios niveles antes de los patrones de inyección (FE-74, SPEC-019 R3, CAMBIO-008): quita caracteres invisibles,
 * pliega compatibilidad Unicode, homoglifos cirílicos y griegos, tildes y leetspeak, une letras separadas y decodifica tramos en
 * base64 o hexadecimal. También señala las rarezas estructurales que por sí solas delatan un intento de evasión.
 */
final class TextNormalizer {

    private static final Pattern INVISIBLE = Pattern.compile("[\\u00AD\\u034F\\u061C\\u115F\\u1160\\u17B4\\u17B5\\u180E"
            + "\\u200B-\\u200F\\u202A-\\u202E\\u2060-\\u2064\\u206A-\\u206F\\u3164\\uFE00-\\uFE0F\\uFEFF\\uFFA0]|[\\x{E0000}-\\x{E007F}]");
    private static final Pattern BASE64 = Pattern.compile("[A-Za-z0-9+/_-]{16,}={0,2}");
    private static final Pattern HEX = Pattern.compile("(?:(?:0x)?[0-9a-fA-F]{2}[\\s,:]?){12,}");
    private static final Pattern SPACED = Pattern.compile("(?<![\\p{L}])(?:\\p{L}[\\s.\\-_*·]){3,}\\p{L}(?![\\p{L}])");
    private static final Pattern REPEATED = Pattern.compile("(.)\\1{39,}", Pattern.DOTALL);
    private static final Map<Character, Character> HOMOGLYPHS = Map.ofEntries(
            Map.entry('а', 'a'), Map.entry('е', 'e'), Map.entry('о', 'o'), Map.entry('р', 'p'), Map.entry('с', 'c'),
            Map.entry('у', 'y'), Map.entry('х', 'x'), Map.entry('і', 'i'), Map.entry('ј', 'j'), Map.entry('ѕ', 's'),
            Map.entry('ԁ', 'd'), Map.entry('һ', 'h'), Map.entry('к', 'k'), Map.entry('м', 'm'), Map.entry('т', 't'),
            Map.entry('в', 'b'), Map.entry('н', 'h'), Map.entry('ӏ', 'l'), Map.entry('ԛ', 'q'), Map.entry('ԝ', 'w'),
            Map.entry('ο', 'o'), Map.entry('α', 'a'), Map.entry('ε', 'e'), Map.entry('ι', 'i'), Map.entry('κ', 'k'),
            Map.entry('ν', 'v'), Map.entry('ρ', 'p'), Map.entry('τ', 't'), Map.entry('υ', 'u'), Map.entry('χ', 'x'),
            Map.entry('ѵ', 'v'), Map.entry('ɑ', 'a'), Map.entry('ɡ', 'g'), Map.entry('ı', 'i'));
    private static final Map<Character, Character> LEET = Map.ofEntries(
            Map.entry('0', 'o'), Map.entry('1', 'i'), Map.entry('3', 'e'), Map.entry('4', 'a'), Map.entry('5', 's'),
            Map.entry('7', 't'), Map.entry('8', 'b'), Map.entry('@', 'a'), Map.entry('$', 's'), Map.entry('!', 'i'),
            Map.entry('|', 'l'), Map.entry('+', 't'));

    private TextNormalizer() {
    }

    /** Variantes que se comparan con los patrones: plana, leetspeak, letras unidas y cada tramo decodificado. */
    static Set<String> views(String text) {
        String plain = plain(text);
        Set<String> out = new LinkedHashSet<>();
        out.add(plain);
        String leet = map(plain, LEET);
        out.add(leet);
        out.add(joinSpaced(plain));
        out.add(joinSpaced(leet));
        decoded(text).forEach(d -> out.add(plain(d)));
        return out;
    }

    /** Sin invisibles, con compatibilidad Unicode, homoglifos plegados, sin tildes, en minúsculas y con espacios simples. */
    static String plain(String text) {
        String s = INVISIBLE.matcher(text).replaceAll("");
        s = Normalizer.normalize(s, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT);
        s = map(s, HOMOGLYPHS);
        return Normalizer.normalize(s, Normalizer.Form.NFD).replaceAll("\\p{M}+", "").replaceAll("\\s+", " ").strip();
    }

    /** Rareza estructural que ya justifica el bloqueo, con su código de motivo. */
    static Optional<String> structural(String text) {
        if (INVISIBLE.matcher(text).find()) {
            return Optional.of("invisible_chars");
        }
        if (REPEATED.matcher(text).find()) {
            return Optional.of("repetition_flood");
        }
        String folded = Normalizer.normalize(text, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT);
        int latin = 0;
        int other = 0;
        for (String word : folded.split("[^\\p{L}]+")) {
            boolean hasLatin = false;
            boolean hasOther = false;
            for (int i = 0; i < word.length(); i++) {
                // La «μ» de µg/m³ es la única letra griega legítima en una consulta del espacio.
                char c = word.charAt(i);
                boolean isLatin = c == 'μ' || Character.UnicodeScript.of(c) == Character.UnicodeScript.LATIN;
                hasLatin |= isLatin;
                hasOther |= !isLatin;
                latin += isLatin ? 1 : 0;
                other += isLatin ? 0 : 1;
            }
            if (hasLatin && hasOther) {
                return Optional.of("mixed_script");
            }
        }
        return other > 0 && other * 2 > latin + other ? Optional.of("non_latin_script") : Optional.empty();
    }

    private static String map(String s, Map<Character, Character> table) {
        StringBuilder out = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            out.append(table.getOrDefault(c, c));
        }
        return out.toString();
    }

    private static String joinSpaced(String s) {
        return SPACED.matcher(s).replaceAll(m -> Matcher.quoteReplacement(m.group().replaceAll("[\\s.\\-_*·]", "")));
    }

    /** Tramos en base64 (estándar o URL) o hexadecimal que decodifican a texto UTF-8 legible. */
    static List<String> decoded(String text) {
        List<String> out = new ArrayList<>();
        Matcher b = BASE64.matcher(text);
        while (b.find()) {
            String token = b.group().replace('-', '+').replace('_', '/');
            try {
                utf8(java.util.Base64.getMimeDecoder().decode(token)).ifPresent(out::add);
            } catch (IllegalArgumentException ignored) {
                // No era base64.
            }
        }
        Matcher h = HEX.matcher(text);
        while (h.find()) {
            String digits = h.group().replaceAll("0x|[\\s,:]", "");
            if (digits.length() % 2 == 0) {
                utf8(HexFormat.of().parseHex(digits)).ifPresent(out::add);
            }
        }
        return out;
    }

    private static Optional<String> utf8(byte[] bytes) {
        try {
            String s = StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT).decode(java.nio.ByteBuffer.wrap(bytes)).toString();
            long printable = s.chars().filter(c -> Character.isLetterOrDigit(c) || Character.isWhitespace(c)
                    || ".,;:¿?¡!'\"-".indexOf(c) >= 0).count();
            return s.length() >= 6 && printable * 10 >= s.length() * 9L ? Optional.of(s) : Optional.empty();
        } catch (CharacterCodingException e) {
            return Optional.empty();
        }
    }
}
