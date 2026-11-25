package pe.edu.pucp.tesis.spazia.shared.internal;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Tiempos del flujo en vivo (03 D-08 L982–L986, SD-03): latido NOTIFY y SSE cada 15 s, {@code resync} tras 45 s sin avisos y ventanas
 * de 1 s por espacio. {@code notifyHeartbeatSeconds = 0} apaga el latido NOTIFY de esta réplica (solo para pruebas).
 */
@ConfigurationProperties(prefix = "spazia.live")
public record LiveProperties(
        @DefaultValue("15") int notifyHeartbeatSeconds,
        @DefaultValue("45") int staleSeconds,
        @DefaultValue("1000") int windowMillis,
        @DefaultValue("15") int sseHeartbeatSeconds) {
}
