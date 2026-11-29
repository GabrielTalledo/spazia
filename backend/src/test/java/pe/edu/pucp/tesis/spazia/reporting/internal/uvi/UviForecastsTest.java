package pe.edu.pucp.tesis.spazia.reporting.internal.uvi;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.io.IOException;
import java.net.http.HttpTimeoutException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;
import pe.edu.pucp.tesis.spazia.space.PublicSpaceQuery;
import pe.edu.pucp.tesis.spazia.space.PublicSpaceQuery.PublicSpaceCard;

/** SPEC-028 R7 (FE-49): con la fuente caída (plazo agotado), 2 peticiones simultáneas hacen 1 llamada y el fallo se recuerda 5 min. */
class UviForecastsTest {

    private static final ZoneId LIMA = ZoneId.of("America/Lima");

    @Test
    @DisplayName("fuente caída: 2 peticiones simultáneas → 1 llamada; otra dentro de 5 min no consulta y, vencido el plazo, sí")
    void failingSourceIsCalledOnceAndRemembered() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        OfficialUviSource down = new OfficialUviSource() {
            @Override
            public String name() {
                return "Fuente";
            }

            @Override
            public String kind() {
                return "official";
            }

            @Override
            public Map<Integer, Double> hourly(double latitude, double longitude, LocalDate date, ZoneId zone)
                    throws IOException, InterruptedException {
                calls.incrementAndGet();
                Thread.sleep(300);
                throw new HttpTimeoutException("plazo agotado");
            }
        };
        UUID space = UUID.randomUUID();
        PublicSpaceQuery spaces = mock(PublicSpaceQuery.class);
        when(spaces.card(any())).thenReturn(Optional.of(new PublicSpaceCard(space, "Losa", "court", "America/Lima", -12.0, -77.0, 10)));
        AtomicReference<Instant> now = new AtomicReference<>(Instant.parse("2031-03-04T15:00:00Z"));
        Clock clock = mock(Clock.class);
        when(clock.instant()).thenAnswer(i -> now.get());
        UviForecasts forecasts = new UviForecasts(mock(JdbcClient.class, RETURNS_DEEP_STUBS), spaces, null, new SimpleMeterRegistry(),
                clock, Duration.ofHours(6), Duration.ofMinutes(5), down);
        LocalDate today = LocalDate.of(2031, 3, 4);

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            CountDownLatch start = new CountDownLatch(1);
            Future<Optional<UviForecasts.Forecast>> a = pool.submit(() -> {
                start.await();
                return forecasts.find(space, today, LIMA);
            });
            Future<Optional<UviForecasts.Forecast>> b = pool.submit(() -> {
                start.await();
                return forecasts.find(space, today, LIMA);
            });
            start.countDown();
            assertThat(a.get()).isEmpty();
            assertThat(b.get()).isEmpty();
        } finally {
            pool.shutdownNow();
        }
        assertThat(calls).hasValue(1);

        now.set(now.get().plus(Duration.ofMinutes(4)));
        assertThat(forecasts.find(space, today, LIMA)).isEmpty();
        assertThat(calls).hasValue(1);

        now.set(now.get().plus(Duration.ofMinutes(2)));
        assertThat(forecasts.find(space, today, LIMA)).isEmpty();
        assertThat(calls).hasValue(2);
    }
}
