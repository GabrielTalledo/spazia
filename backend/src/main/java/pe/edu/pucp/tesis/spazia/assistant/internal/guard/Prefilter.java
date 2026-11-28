package pe.edu.pucp.tesis.spazia.assistant.internal.guard;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.time.Clock;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

/** Primera barrera, sin modelo: patrones de inyección versionados y límite de tasa por usuario e IP (FE-74, SPEC-019 R3). */
@Component
public class Prefilter {

    private record Window(long minute, int count) {
    }

    private final List<Pattern> patterns;
    private final Map<String, Window> windows = new ConcurrentHashMap<>();
    private final Clock clock;
    private final int perUser;
    private final int perIp;

    Prefilter(Clock clock, @Value("${spazia.assistant.rate.per-user-per-minute:10}") int perUser,
            @Value("${spazia.assistant.rate.per-ip-per-minute:60}") int perIp) {
        this.clock = clock;
        this.perUser = perUser;
        this.perIp = perIp;
        try {
            patterns = new ClassPathResource("assistant/prompts/injection-patterns.v1.txt")
                    .getContentAsString(StandardCharsets.UTF_8).lines().map(String::strip)
                    .filter(l -> !l.isEmpty() && !l.startsWith("#")).map(Pattern::compile).toList();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public boolean suspicious(String question) {
        String plain = Normalizer.normalize(question, Normalizer.Form.NFD).replaceAll("\\p{M}+", "").toLowerCase(Locale.ROOT)
                .replaceAll("\\s+", " ");
        return patterns.stream().anyMatch(p -> p.matcher(plain).find());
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
