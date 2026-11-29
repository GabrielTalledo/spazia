package pe.edu.pucp.tesis.spazia.assistant.internal.chat;

import io.micrometer.core.instrument.MeterRegistry;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import pe.edu.pucp.tesis.spazia.assistant.internal.guard.FreeText;
import pe.edu.pucp.tesis.spazia.assistant.internal.tools.ToolExecutor;
import pe.edu.pucp.tesis.spazia.assistant.internal.verify.FigureVerifier;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * Caché de respuestas del chat (CAMBIO-008): clave por rol, espacio, día de Lima, versión del prompt y pregunta normalizada, con TTL
 * corto. Antes de reutilizar se vuelven a ejecutar las mismas consultas con la autorización de quien pregunta, sin llamar al modelo:
 * si la huella de los datos cambió, o algo no le corresponde, no hay acierto. Así un dato propio nunca llega a otra persona.
 */
@Component
class ResponseCache {

    record Call(String tool, Map<String, Object> input) {
    }

    record Entry(String text, List<Call> calls, String fingerprint) {
    }

    /** Respuesta reutilizable con los resultados recién consultados. */
    record Hit(String text, List<Call> calls, List<ToolExecutor.Outcome> results) {
    }

    private final JdbcClient jdbc;
    private final JsonMapper mapper;
    private final ToolExecutor executor;
    private final MeterRegistry meters;
    private final Clock clock;
    private final Duration ttl;

    ResponseCache(JdbcClient jdbc, JsonMapper mapper, ToolExecutor executor, MeterRegistry meters, Clock clock,
            @Value("${spazia.assistant.response-cache.ttl:5m}") Duration ttl) {
        this.jdbc = jdbc;
        this.mapper = mapper;
        this.executor = executor;
        this.meters = meters;
        this.clock = clock;
        this.ttl = ttl;
    }

    private boolean enabled() {
        return !ttl.isZero() && !ttl.isNegative();
    }

    String key(String role, UUID space, String promptVersion, String question) {
        LocalDate day = clock.instant().atZone(FigureVerifier.LIMA).toLocalDate();
        return Hashes.sha256(String.join("|", "assistant", role, space.toString(), day.toString(), promptVersion,
                FreeText.normalized(question)));
    }

    Optional<Hit> lookup(String key, ToolExecutor.Context ctx) {
        if (!enabled()) {
            return Optional.empty();
        }
        Optional<Hit> hit = jdbc.sql("SELECT content::text FROM ai_response_cache WHERE cache_key = ? AND expires_at > ?")
                .params(key, Timestamp.from(clock.instant())).query(String.class).optional()
                .flatMap(json -> replay(mapper.readValue(json, new TypeReference<Entry>() {
                }), ctx));
        meters.counter("spazia_ai_response_cache_total", "result", hit.isPresent() ? "hit" : "miss").increment();
        return hit;
    }

    private Optional<Hit> replay(Entry entry, ToolExecutor.Context ctx) {
        List<ToolExecutor.Outcome> results = new ArrayList<>();
        for (Call call : entry.calls()) {
            ToolExecutor.Outcome outcome = executor.execute(ctx, call.tool(), call.input());
            if (!outcome.ok()) {
                return Optional.empty();
            }
            results.add(outcome);
        }
        return fingerprint(results.stream().map(ToolExecutor.Outcome::data).toList()).equals(entry.fingerprint())
                ? Optional.of(new Hit(entry.text(), entry.calls(), results)) : Optional.empty();
    }

    /** Huella de los datos que sustentan la respuesta, estable ante el orden de las claves. */
    private String fingerprint(List<?> data) {
        Object plain = mapper.readValue(mapper.writeValueAsString(data), Object.class);
        return Hashes.sha256(mapper.writeValueAsString(canonical(plain)));
    }

    private static Object canonical(Object value) {
        if (value instanceof Map<?, ?> map) {
            Map<String, Object> sorted = new TreeMap<>();
            map.forEach((k, v) -> sorted.put(String.valueOf(k), canonical(v)));
            return sorted;
        }
        return value instanceof List<?> list ? list.stream().map(ResponseCache::canonical).toList() : value;
    }

    void put(String key, String text, List<Call> calls, List<?> data, String model, String promptVersion) {
        if (!enabled() || calls.isEmpty()) {
            return;
        }
        jdbc.sql("""
                        INSERT INTO ai_response_cache (cache_key, feature, model, prompt_version, content, created_at, expires_at)
                        VALUES (?, 'assistant', ?, ?, CAST(? AS jsonb), ?, ?)
                        ON CONFLICT (cache_key) DO UPDATE SET content = excluded.content, model = excluded.model,
                               created_at = excluded.created_at, expires_at = excluded.expires_at""")
                .params(key, model == null ? "unknown" : model, promptVersion,
                        mapper.writeValueAsString(new Entry(text, calls, fingerprint(data))),
                        Timestamp.from(clock.instant()), Timestamp.from(clock.instant().plus(ttl)))
                .update();
    }
}
