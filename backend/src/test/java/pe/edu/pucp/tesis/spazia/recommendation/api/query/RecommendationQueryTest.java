package pe.edu.pucp.tesis.spazia.recommendation.api.query;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;
import pe.edu.pucp.tesis.spazia.telemetry.ReadingsView;

/** CAMBIO-020: la humedad se lee con el código del catálogo y sube el nivel de calor. */
class RecommendationQueryTest {

    @Test
    void laHumedadMedidaSubeElNivelDeCalor() {
        Instant now = Instant.parse("2026-07-01T17:00:00Z");
        UUID spaceId = UUID.randomUUID();
        ReadingsView readings = mock(ReadingsView.class);
        when(readings.latest(spaceId, "temperature")).thenReturn(Optional.of(new ReadingsView.Latest(30.0, now)));
        when(readings.latest(spaceId, "relative_humidity")).thenReturn(Optional.of(new ReadingsView.Latest(75.0, now)));
        JdbcClient jdbc = mock(JdbcClient.class, RETURNS_DEEP_STUBS);
        when(jdbc.sql(anyString()).param(any()).param(any()).query(String.class).optional()).thenReturn(Optional.empty());

        var out = new RecommendationQuery(jdbc, readings, Clock.fixed(now, ZoneOffset.UTC)).current(spaceId);

        assertThat(out).extracting(m -> m.get("code") + ":" + m.get("level"))
                .containsExactly("hydration:warning", "shade_break:warning");
    }
}
