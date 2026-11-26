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
    private static final java.util.regex.Pattern TRACEPARENT = java.util.regex.Pattern.compile("[0-9a-f]{2}-[0-9a-f]{32}-[0-9a-f]{16}-[0-9a-f]{2}");

    private final JdbcClient jdbc;

    LiveNotifier(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void stateChanged(UUID space, Instant updatedAt) {
        long version = Math.addExact(Math.multiplyExact(updatedAt.getEpochSecond(), 1_000_000L), updatedAt.getNano() / 1_000L);
        // La traza del mensaje en curso viaja en el aviso: cualquier réplica que lo entregue puede marcar sse_send (DLT-020).
        String trace = MDC.get("traceparent");
        boolean traced = trace != null && TRACEPARENT.matcher(trace).matches();
        String payload = "{\"space_id\":\"%s\",\"kind\":\"state\",\"version\":%d%s}".formatted(space, version,
                traced ? ",\"traceparent\":\"" + trace + "\"" : "");
        jdbc.sql("SELECT pg_notify(:channel, :payload)").param("channel", CHANNEL).param("payload", payload).query().singleRow();
        // Marca del salto NOTIFY (la entrega ocurre al confirmar la transacción).
        HopLog.mark("notify", trace, System.currentTimeMillis(), version);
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
