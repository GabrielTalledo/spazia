package pe.edu.pucp.tesis.spazia.assistant.internal.chat;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.SqlParameterValue;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import pe.edu.pucp.tesis.spazia.assistant.internal.model.ModelPort;
import tools.jackson.databind.json.JsonMapper;

/**
 * Costo y metadatos de cada llamada del chat (FE-93, SPEC-019 R12, R13; CAMBIO-008): tokens con caché leída y escrita, identificador
 * de la petición del proveedor, parámetros efectivos y tasa de acierto de la caché del prompt. Nunca el texto. Público para que
 * «¿Conviene ir ahora?» registre sus llamadas con la misma contabilidad (CAMBIO-019).
 */
@Component
public class CallRecorder {

    private final JdbcClient jdbc;
    private final JsonMapper mapper;
    private final MeterRegistry meters;
    private final Clock clock;
    private final double inputPrice;
    private final double outputPrice;
    private final double cacheReadPrice;
    private final double cacheWritePrice;
    private final Counter uncached;
    private final Counter cacheRead;
    private final Counter cacheWrite;

    /** Datos comunes de las filas de una pregunta. */
    public record Origin(UUID userId, UUID spaceId, UUID conversationId, UUID questionId, int step, String promptVersion) {
    }

    CallRecorder(JdbcClient jdbc, JsonMapper mapper, MeterRegistry meters, Clock clock,
            @Value("${spazia.assistant.pricing.input-per-mtok:0.10}") double input,
            @Value("${spazia.assistant.pricing.output-per-mtok:0.50}") double output,
            @Value("${spazia.assistant.pricing.cache-read-per-mtok:0.01}") double read,
            @Value("${spazia.assistant.pricing.cache-write-per-mtok:0.125}") double write) {
        this.jdbc = jdbc;
        this.mapper = mapper;
        this.meters = meters;
        this.clock = clock;
        this.inputPrice = input;
        this.outputPrice = output;
        this.cacheReadPrice = read;
        this.cacheWritePrice = write;
        this.uncached = meters.counter("spazia_ai_cache_tokens_total", "kind", "uncached");
        this.cacheRead = meters.counter("spazia_ai_cache_tokens_total", "kind", "read");
        this.cacheWrite = meters.counter("spazia_ai_cache_tokens_total", "kind", "write");
        Gauge.builder("spazia_ai_prompt_cache_hit_ratio", this, CallRecorder::hitRatio).register(meters);
    }

    private double hitRatio() {
        double total = uncached.count() + cacheRead.count() + cacheWrite.count();
        return total == 0 ? 0 : cacheRead.count() / total;
    }

    /** Peor caso en USD de una llamada con esa entrada y esa salida máxima. */
    double worstCaseUsd(int inputTokens, int maxOutputTokens) {
        return (inputTokens * Math.max(inputPrice, cacheWritePrice) + maxOutputTokens * outputPrice) / 1_000_000;
    }

    /** Registra la llamada atendida y devuelve su costo. */
    public BigDecimal succeeded(Origin origin, ModelPort.ModelResponse response, Instant start) {
        ModelPort.Usage u = response.usage();
        BigDecimal cost = BigDecimal.valueOf((u.inputTokens() * inputPrice + u.outputTokens() * outputPrice
                + u.cacheReadTokens() * cacheReadPrice + u.cacheWriteTokens() * cacheWritePrice) / 1_000_000)
                .setScale(6, RoundingMode.UP);
        uncached.increment(u.inputTokens());
        cacheRead.increment(u.cacheReadTokens());
        cacheWrite.increment(u.cacheWriteTokens());
        insert(origin, "succeeded", response.model(), u, cost, start, null, response.requestId(), response.effective());
        return cost;
    }

    public void failed(Origin origin, ModelPort.ModelUnavailable error, Instant start) {
        insert(origin, "failed", null, new ModelPort.Usage(0, 0, 0, 0), BigDecimal.ZERO, start, error.getMessage(),
                error.requestId(), Map.of());
    }

    private void insert(Origin o, String status, String model, ModelPort.Usage u, BigDecimal cost, Instant start, String error,
            String requestId, Map<String, Object> effective) {
        long latency = Duration.between(start, clock.instant()).toMillis();
        jdbc.sql("""
                        INSERT INTO ai_call (ai_call_id, app_user_id, space_id, ai_conversation_id, ts, status, model, reserved_cost_usd,
                                             cost_usd, tokens_in, tokens_out, latency_ms, ai_question_id, feature, step,
                                             cache_read_tokens, cache_write_tokens, prompt_version, error_code, provider_request_id,
                                             effective_params)
                        VALUES (?, ?, ?, ?, ?, ?, ?, 0, ?, ?, ?, ?, ?, 'assistant', ?, ?, ?, ?, ?, ?, CAST(? AS jsonb))""")
                .param(UUID.randomUUID()).param(o.userId()).param(o.spaceId()).param(o.conversationId())
                .param(Timestamp.from(start)).param(status).param(model == null ? "unknown" : model).param(cost)
                .param(u.inputTokens()).param(u.outputTokens()).param((int) latency).param(o.questionId()).param(o.step())
                .param(u.cacheReadTokens()).param(u.cacheWriteTokens()).param(o.promptVersion())
                .param(new SqlParameterValue(Types.VARCHAR, error)).param(new SqlParameterValue(Types.VARCHAR, requestId))
                .param(new SqlParameterValue(Types.VARCHAR, effective.isEmpty() ? null : mapper.writeValueAsString(effective)))
                .update();
        meters.timer("spazia_ai_latency_seconds").record(Duration.ofMillis(latency));
        meters.counter("spazia_ai_cost_usd_total", "feature", "assistant").increment(cost.doubleValue());
    }
}
