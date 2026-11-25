package pe.edu.pucp.tesis.spazia.devices.internal;

import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Cubos de fichas en {@code rate_bucket} (AP-22) con reloj externo: el relleno usa el instante dado y nunca retrocede (un mensaje
 * más antiguo que el último no devuelve fichas). Debe llamarse dentro de una transacción: la fila se bloquea con {@code FOR UPDATE}.
 */
final class RateBuckets {

    record Limit(String scope, double capacity, double perSecond) {
    }

    private record State(double tokens, Instant refilledAt) {
    }

    private final JdbcClient jdbc;

    RateBuckets(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Resultado de un paso del cubo: fichas restantes, instante de relleno y si el mensaje entra. */
    record Step(double tokens, Instant refilledAt, boolean granted) {
    }

    /** Rellena según el tiempo transcurrido y consume una ficha si la hay. Sin tolerancia de desorden. */
    boolean take(Limit limit, String subject, Instant at) {
        return take(limit, subject, at, Duration.ZERO);
    }

    /** Como {@link #take(Limit, String, Instant)}, con tolerancia a la entrega desordenada de la cola estándar. */
    boolean take(Limit limit, String subject, Instant at, Duration reorderTolerance) {
        State s = load(limit.scope(), subject).orElse(new State(limit.capacity(), at));
        Step step = step(s.tokens(), s.refilledAt(), limit, at, reorderTolerance);
        save(limit.scope(), subject, step.tokens(), step.refilledAt());
        return step.granted();
    }

    /**
     * Un mensaje estrictamente anterior al último visto, dentro de la tolerancia, llegó tarde por el desorden de SQS estándar: su
     * tiempo ya se rellenó y se descartó por el tope del cubo, así que cobrarle otra ficha castigaría un ritmo legítimo. Entra sin
     * consumir. Fuera de la tolerancia, o con el mismo instante que el último (ráfaga real), consume como siempre.
     */
    static Step step(double tokens, Instant last, Limit limit, Instant at, Duration reorderTolerance) {
        if (at.isBefore(last) && !Duration.between(at, last).minus(reorderTolerance).isPositive()) {
            return new Step(tokens, last, true);
        }
        double elapsed = at.isAfter(last) ? Duration.between(last, at).toNanos() / 1e9 : 0;
        double refilled = Math.min(limit.capacity(), tokens + elapsed * limit.perSecond());
        boolean granted = refilled >= 1;
        return new Step(granted ? refilled - 1 : refilled, at.isAfter(last) ? at : last, granted);
    }

    /**
     * Cuenta el mensaje en el segundo de {@code received_at} que le corresponde y dice si el segundo sigue dentro de {@code max}.
     * La cuenta no depende del orden de entrega (SQS estándar) ni regala fichas: 6 msg/s exceden 5 aunque lleguen desordenados,
     * y 4 msg/s de una cola atrasada nunca los exceden. Un segundo por fila ({@code <subject>/<epoch>}); las de más de 10 min se borran.
     */
    boolean countInSecond(String scope, String subject, Instant at, int max) {
        Instant bin = at.truncatedTo(java.time.temporal.ChronoUnit.SECONDS);
        jdbc.sql("DELETE FROM rate_bucket WHERE scope = ? AND subject_key LIKE ? AND refilled_at < ?")
                .param(scope).param(subject + "/%").param(utc(bin.minus(Duration.ofMinutes(10)))).update();
        Float count = jdbc.sql("""
                        INSERT INTO rate_bucket (scope, subject_key, tokens, refilled_at) VALUES (?, ?, 1, ?)
                        ON CONFLICT (scope, subject_key) DO UPDATE SET tokens = rate_bucket.tokens + 1
                        RETURNING tokens
                        """)
                .param(scope).param(subject + "/" + bin.getEpochSecond()).param(utc(bin))
                .query(Float.class).single();
        return count <= max;
    }

    private static OffsetDateTime utc(Instant instant) {
        return OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
    }

    /** Registra un exceso en {@code at}. */
    void mark(Limit limit, String subject, Instant at) {
        save(limit.scope(), subject, 0, at);
    }

    /** Verdadero si el último exceso quedó al menos {@code calm} antes de {@code at}. */
    boolean idleSince(Limit limit, String subject, Instant at, Duration calm) {
        return load(limit.scope(), subject).map(s -> !s.refilledAt().plus(calm).isAfter(at)).orElse(true);
    }

    private java.util.Optional<State> load(String scope, String subject) {
        List<State> rows = jdbc.sql("SELECT tokens, refilled_at FROM rate_bucket WHERE scope = ? AND subject_key = ? FOR UPDATE")
                .param(scope).param(subject)
                .query((rs, i) -> new State(rs.getDouble(1), rs.getObject(2, OffsetDateTime.class).toInstant()))
                .list();
        return rows.stream().findFirst();
    }

    private void save(String scope, String subject, double tokens, Instant refilledAt) {
        jdbc.sql("""
                        INSERT INTO rate_bucket (scope, subject_key, tokens, refilled_at) VALUES (?, ?, ?, ?)
                        ON CONFLICT (scope, subject_key) DO UPDATE SET tokens = excluded.tokens, refilled_at = excluded.refilled_at
                        """)
                .param(scope).param(subject).param((float) tokens).param(OffsetDateTime.ofInstant(refilledAt, ZoneOffset.UTC))
                .update();
    }
}
