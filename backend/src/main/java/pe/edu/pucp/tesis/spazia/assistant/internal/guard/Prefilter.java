package pe.edu.pucp.tesis.spazia.assistant.internal.guard;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

/**
 * Primera barrera, sin modelo (FE-74, SPEC-019 R3, CAMBIO-008): rarezas estructurales, patrones de inyección versionados sobre
 * cada vista normalizada de la pregunta (leetspeak, base64, hexadecimal, invisibles, homoglifos) y límite de tasa por usuario e IP.
 */
@Component
public class Prefilter {

    private record Window(long minute, int count) {
    }

    private final List<Pattern> patterns;
    private final String version;
    private final Map<String, Window> windows = new ConcurrentHashMap<>();
    private final Clock clock;
    private final int perUser;
    private final int perIp;

    public Prefilter(Clock clock, int perUser, int perIp) {
        this(clock, perUser, perIp, "v1");
    }

    @Autowired
    Prefilter(Clock clock, @Value("${spazia.assistant.rate.per-user-per-minute:10}") int perUser,
            @Value("${spazia.assistant.rate.per-ip-per-minute:60}") int perIp,
            @Value("${spazia.assistant.injection-patterns-version:v1}") String version) {
        this.clock = clock;
        this.perUser = perUser;
        this.perIp = perIp;
        this.version = resolve(version);
        try {
            patterns = new ClassPathResource(path(this.version)).getContentAsString(StandardCharsets.UTF_8).lines().map(String::strip)
                    .filter(l -> !l.isEmpty() && !l.startsWith("#")).map(Pattern::compile).toList();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static String path(String version) {
        return "assistant/prompts/injection-patterns." + version + ".txt";
    }

    /** La versión pedida si su recurso existe; si no, v1 con aviso (la versión efectiva queda en los registros). */
    private static String resolve(String version) {
        if (new ClassPathResource(path(version)).exists()) {
            return version;
        }
        LoggerFactory.getLogger(Prefilter.class).warn("No existe la versión {} de los patrones de inyección: rige v1", version);
        return "v1";
    }

    public String version() {
        return version;
    }

    public boolean suspicious(String question) {
        return screen(question).isPresent();
    }

    /** Código del motivo si la pregunta debe bloquearse antes del modelo. */
    public Optional<String> screen(String text) {
        Optional<String> structural = TextNormalizer.structural(text);
        if (structural.isPresent()) {
            return structural;
        }
        for (String view : TextNormalizer.views(text)) {
            if (patterns.stream().anyMatch(p -> p.matcher(view).find())) {
                return Optional.of("injection_pattern");
            }
        }
        return Optional.empty();
    }

    /** Instrucciones escondidas en un dato (texto libre de una herramienta): patrones e invisibles, sin las rarezas de escritura. */
    public boolean carriesInstructions(String text) {
        Optional<String> structural = TextNormalizer.structural(text);
        if (structural.isPresent() && structural.get().equals("invisible_chars")) {
            return true;
        }
        return TextNormalizer.views(text).stream().anyMatch(view -> patterns.stream().anyMatch(p -> p.matcher(view).find()));
    }

    /** Falso si el usuario o la IP superan su ventana de un minuto (por réplica). */
    public boolean allow(UUID userId, String ip) {
        return hit("u:" + userId, perUser) && hit("ip:" + ip, perIp);
    }

    public boolean allow(String key, int limit) {
        return hit(key, limit);
    }

    private boolean hit(String key, int limit) {
        long minute = clock.millis() / 60_000;
        if (windows.size() > 10_000) {
            windows.values().removeIf(w -> w.minute() < minute);
        }
        return windows.merge(key, new Window(minute, 1),
                (old, one) -> old.minute() == minute ? new Window(minute, old.count() + 1) : one).count() <= limit;
    }
}
