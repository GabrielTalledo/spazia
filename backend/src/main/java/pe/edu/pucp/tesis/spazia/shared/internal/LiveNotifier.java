package pe.edu.pucp.tesis.spazia.shared.internal;

import java.time.Instant;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.slf4j.MDC;
import pe.edu.pucp.tesis.spazia.shared.HopLog;
import pe.edu.pucp.tesis.spazia.shared.LiveStateNotifier;

/**
 * Avisa a las réplicas que el estado de un espacio cambió (03 D-02 L250, D-08 L982): canal {@code spazia_live} con solo la clave
 * {@code {space_id, kind, version}}. PostgreSQL entrega {@code pg_notify} al confirmar la transacción y lo descarta si se revierte,
 * de modo que nadie ve un cambio que no quedó guardado. {@code version} = {@code updated_at} en microsegundos desde la época.
 */
@Component
class LiveNotifier implements LiveStateNotifier {

    static final String CHANNEL = "spazia_live";

    private final JdbcClient jdbc;

    LiveNotifier(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void stateChanged(UUID space, Instant updatedAt) {
        long version = Math.addExact(Math.multiplyExact(updatedAt.getEpochSecond(), 1_000_000L), updatedAt.getNano() / 1_000L);
        String payload = "{\"space_id\":\"%s\",\"kind\":\"state\",\"version\":%d}".formatted(space, version);
        jdbc.sql("SELECT pg_notify(:channel, :payload)").param("channel", CHANNEL).param("payload", payload).query().singleRow();
        // Marca del salto NOTIFY con la traza del mensaje en curso (la entrega ocurre al confirmar la transacción).
        String trace = MDC.get("traceparent");
        HopLog.mark("notify", trace, System.currentTimeMillis(), version);
        HopLog.pending(space, trace);
    }

    @Override
    public void alertChanged(UUID space, String data) {
        String payload = "{\"space_id\":\"%s\",\"kind\":\"alert\",\"data\":%s}".formatted(space, data);
        jdbc.sql("SELECT pg_notify(:channel, :payload)").param("channel", CHANNEL).param("payload", payload).query().singleRow();
    }

    @Override
    public void commandChanged(UUID space, String data) {
        String payload = "{\"space_id\":\"%s\",\"kind\":\"command\",\"data\":%s}".formatted(space, data);
        jdbc.sql("SELECT pg_notify(:channel, :payload)").param("channel", CHANNEL).param("payload", payload).query().singleRow();
    }
}
