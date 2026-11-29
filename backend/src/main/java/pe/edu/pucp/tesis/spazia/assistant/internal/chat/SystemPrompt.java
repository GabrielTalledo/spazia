package pe.edu.pucp.tesis.spazia.assistant.internal.chat;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.HexFormat;
import java.util.Locale;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

/**
 * Instrucciones del chat en la versión configurada, con un código de control aleatorio por arranque en el lugar de
 * {@code {{canary}}} (FE-74, LLM07, CAMBIO-008). El código nunca se registra: si aparece en una respuesta, hubo fuga.
 */
@Component
class SystemPrompt {

    private static final String MARKER = "{{canary}}";

    private final String version;
    private final String canary;
    private final String text;
    private final String digest;

    SystemPrompt(@Value("${spazia.assistant.prompt-version:v1}") String requested) {
        this.version = resolve(requested);
        byte[] random = new byte[8];
        new SecureRandom().nextBytes(random);
        this.canary = "SPZ-CTRL-" + HexFormat.of().formatHex(random);
        try {
            String template = new ClassPathResource(path(version)).getContentAsString(StandardCharsets.UTF_8);
            this.text = template.replace(MARKER, canary);
            this.digest = Hashes.sha256(template).substring(0, 12);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static String path(String version) {
        return "assistant/prompts/system." + version + ".md";
    }

    /** Admite «v2» o «2»; sin el recurso de esa versión rige v1 con aviso. */
    private static String resolve(String requested) {
        String v = requested == null || requested.isBlank() ? "v1" : requested.strip().toLowerCase(Locale.ROOT);
        v = v.startsWith("v") ? v : "v" + v;
        if (new ClassPathResource(path(v)).exists()) {
            return v;
        }
        LoggerFactory.getLogger(SystemPrompt.class).warn("No existe la versión {} de las instrucciones del asistente: rige v1", v);
        return "v1";
    }

    String version() {
        return version;
    }

    String text() {
        return text;
    }

    /** Huella de la plantilla sin el código de control: cambia la clave de la caché si se editan las instrucciones. */
    String digest() {
        return digest;
    }

    String canary() {
        return canary;
    }

    @Override
    public String toString() {
        return "SystemPrompt[version=" + version + "]";
    }
}
