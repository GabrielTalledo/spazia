package pe.edu.pucp.tesis.spazia.assistant.internal.narration;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.SqlParameterValue;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import pe.edu.pucp.tesis.spazia.assistant.internal.model.ModelPort;
import pe.edu.pucp.tesis.spazia.reporting.Insights;
import pe.edu.pucp.tesis.spazia.reporting.Narration;
import pe.edu.pucp.tesis.spazia.reporting.NarrationRequest;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * Persistencia de la narración (FE-115, FE-116, SPEC-020 R6 y R9): caché por contenido y metadatos de cada pregunta, llamada y
 * bloqueo en las tablas de la capa de IA. Los hechos no se guardan y el texto solo vive en la caché de narraciones (D-10).
 */
@Component
class NarrationLedger {

    private static final Duration CACHE_TTL = Duration.ofDays(30);

    record Cached(List<Narration.Paragraph> paragraphs, String model, Insights insights) {
    }

    /** Pregunta en curso: reserva, función, versión del prompt, rol (nulo en tareas) e inicio de la llamada. */
    record Entry(UUID questionId, String feature, String promptVersion, String role, Instant start) {
    }

    private final JdbcClient jdbc;
    private final JsonMapper mapper;
    private final Clock clock;

    NarrationLedger(JdbcClient jdbc, JsonMapper mapper, Clock clock) {
        this.jdbc = jdbc;
        this.mapper = mapper;
        this.clock = clock;
    }

    /** Rol de quien pide, en minúsculas; nulo en tareas sin usuario. */
    String role(UUID userId) {
        return userId == null ? null
                : jdbc.sql("SELECT role FROM app_user WHERE app_user_id = :u").param("u", userId).query(String.class).optional()
                        .orElse("user");
    }

    Optional<Cached> lookup(String key) {
        return jdbc.sql("SELECT content::text FROM ai_response_cache WHERE cache_key = :k AND expires_at > :now")
                .param("k", key).param("now", Timestamp.from(clock.instant())).query(String.class).optional().map(json -> {
                    var node = mapper.readTree(json);
                    return new Cached(mapper.readValue(node.path("paragraphs").toString(), new TypeReference<List<Narration.Paragraph>>() {
                    }), node.path("model").asString(),
                            node.has("insights") ? mapper.readValue(node.path("insights").toString(), Insights.class) : Insights.NONE);
                });
    }

    void store(String key, String feature, String promptVersion, String model, List<Narration.Paragraph> paragraphs,
               Insights insights) {
        Instant now = clock.instant();
        String content = mapper.writeValueAsString(Map.of("paragraphs", paragraphs, "model", model, "insights", insights));
        jdbc.sql("""
                INSERT INTO ai_response_cache (cache_key, feature, model, prompt_version, content, created_at, expires_at)
                VALUES (:k, :f, :m, :pv, CAST(:c AS jsonb), :at, :exp)
                ON CONFLICT (cache_key) DO UPDATE SET content = CAST(:c AS jsonb), created_at = :at, expires_at = :exp, model = :m
                """).param("k", key).param("f", feature).param("m", model).param("pv", promptVersion).param("c", content)
                .param("at", Timestamp.from(now)).param("exp", Timestamp.from(now.plus(CACHE_TTL))).update();
    }

    /** Un acierto de caché no cobra: queda como pregunta respondida sin pasos, para contar los aciertos del panel. */
    void cacheHit(NarrationRequest r, String feature, String promptVersion, String model) {
        Instant now = clock.instant();
        jdbc.sql("""
                INSERT INTO ai_question (ai_question_id, feature, app_user_id, role, space_id, status, reserved_usd, cost_usd, steps,
                                         model, prompt_version, created_at, finished_at, latency_ms)
                VALUES (:id, :f, :u, :role, :s, 'answered', 0, 0, 0, :m, :pv, :at, :at, 0)
                """).param("id", UUID.randomUUID()).param("f", feature).param("u", new SqlParameterValue(Types.OTHER, r.requestedBy()))
                .param("role", new SqlParameterValue(Types.VARCHAR, role(r.requestedBy()))).param("s", r.spaceId())
                .param("m", model).param("pv", promptVersion).param("at", Timestamp.from(now)).update();
    }

    /** La reserva de una tarea sin usuario no se atribuye a ningún rol (en el panel figura como sistema). */
    void system(UUID questionId) {
        jdbc.sql("UPDATE ai_question SET role = NULL WHERE ai_question_id = :q AND app_user_id IS NULL").param("q", questionId).update();
    }

    /** Una fila en {@code ai_call} y los metadatos de la pregunta; {@code error} nulo si la llamada sirvió. */
    void call(Entry e, NarrationRequest r, ModelPort.ModelResponse response, String model, BigDecimal cost, String error,
              int unverified) {
        ModelPort.Usage u = response == null ? new ModelPort.Usage(0, 0, 0, 0) : response.usage();
        int latency = (int) Duration.between(e.start(), clock.instant()).toMillis();
        jdbc.sql("""
                INSERT INTO ai_call (ai_call_id, app_user_id, space_id, ts, status, model, reserved_cost_usd, cost_usd, tokens_in,
                                     tokens_out, latency_ms, ai_question_id, feature, step, cache_read_tokens, cache_write_tokens,
                                     prompt_version, error_code)
                VALUES (:id, :u, :s, :ts, :st, :m, 0, :c, :ti, :to, :l, :q, :f, 1, :cr, :cw, :pv, :e)
                """).param("id", UUID.randomUUID()).param("u", new SqlParameterValue(Types.OTHER, r.requestedBy()))
                .param("s", r.spaceId()).param("ts", Timestamp.from(e.start())).param("st", error == null ? "succeeded" : "failed")
                .param("m", model).param("c", cost).param("ti", u.inputTokens()).param("to", u.outputTokens()).param("l", latency)
                .param("q", e.questionId()).param("f", e.feature()).param("cr", u.cacheReadTokens()).param("cw", u.cacheWriteTokens())
                .param("pv", e.promptVersion()).param("e", new SqlParameterValue(Types.VARCHAR, error)).update();
        jdbc.sql("""
                UPDATE ai_question SET steps = 1, omitted_figures = :o, block_layer = :layer, model = :m, prompt_version = :pv,
                       latency_ms = :l WHERE ai_question_id = :q
                """).param("o", unverified).param("layer", new SqlParameterValue(Types.VARCHAR, unverified > 0 ? "output" : null))
                .param("m", model).param("pv", e.promptVersion()).param("l", latency).param("q", e.questionId()).update();
    }

    void blocked(Entry e, NarrationRequest r, String reasonCode) {
        jdbc.sql("""
                INSERT INTO ai_block_event (ai_block_event_id, ts, feature, layer, reason_code, role, app_user_id, space_id, ai_question_id)
                VALUES (:id, :ts, :f, 'output', :reason, :role, :u, :s, :q)
                """).param("id", UUID.randomUUID()).param("ts", Timestamp.from(clock.instant())).param("f", e.feature())
                .param("reason", reasonCode).param("role", new SqlParameterValue(Types.VARCHAR, e.role()))
                .param("u", new SqlParameterValue(Types.OTHER, r.requestedBy())).param("s", r.spaceId()).param("q", e.questionId())
                .update();
    }
}
