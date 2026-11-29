package pe.edu.pucp.tesis.spazia.booking.internal.suggest;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;
import pe.edu.pucp.tesis.spazia.booking.BookingFixture;
import pe.edu.pucp.tesis.spazia.booking.ExpectedCondition;
import pe.edu.pucp.tesis.spazia.booking.ExpectedConditionSource;
import pe.edu.pucp.tesis.spazia.booking.internal.BookingStore;
import pe.edu.pucp.tesis.spazia.booking.internal.BookingStore.ReservationRow;
import pe.edu.pucp.tesis.spazia.booking.internal.ReservationService;
import pe.edu.pucp.tesis.spazia.space.SpaceDirectory;

/**
 * FE-13 (SPEC-025 R17–R18): las sugerencias tienen severidad pronosticada menor que la de la reserva y la reserva no cambia; sin
 * pronóstico, lista vacía con {@code no_forecast}.
 */
@SpringBootTest(properties = "spazia.scheduling.poll-enabled=false")
class SuggestionServiceTest {

    @Autowired
    JdbcClient jdbc;

    @Autowired
    BookingStore store;

    @Autowired
    SpaceDirectory spaces;

    @Autowired
    ReservationService reservations;

    @Autowired
    TransactionTemplate tx;

    private SuggestionService service(ExpectedConditionSource source) {
        StaticListableBeanFactory beans = new StaticListableBeanFactory(Map.of("forecast", source));
        return new SuggestionService(store, spaces, beans.getBeanProvider(ExpectedConditionSource.class), jdbc, Clock.systemUTC());
    }

    @Test
    @DisplayName("R17–R18: cada propuesta es menos severa y la reserva queda idéntica; sin pronóstico, no_forecast y lista vacía")
    void suggestionsAreMilderAndNeverTouchTheReservation() {
        BookingFixture fx = new BookingFixture(jdbc);
        UUID space = fx.space(30);
        fx.policy(space, false, false, 3, 1);
        UUID ana = fx.person("user");
        Instant noon = BookingFixture.at(3, 12);
        ReservationRow booked = tx.execute(s -> reservations.book(space, ana, noon, noon.plusSeconds(3600), 1, null, Instant.now()));
        ExpectedConditionSource byHour = (s, from, to) -> new ExpectedCondition(
                from.atZone(BookingFixture.LIMA).getHour() < 9 ? "low" : "high", "hourly_profile", 6);

        SuggestionService.Result result = service(byHour).suggest(space, booked.reservationId(), ana);

        assertThat(result.reason()).isEqualTo("ok");
        assertThat(result.currentSeverity()).isEqualTo(2);
        assertThat(result.items()).isNotEmpty().hasSizeLessThanOrEqualTo(3)
                .allSatisfy(o -> assertThat(o.severity()).isLessThan(result.currentSeverity()));
        assertThat(store.find(space, booked.reservationId(), false)).contains(booked);

        SuggestionService.Result none = service((s, from, to) -> ExpectedCondition.insufficient()).suggest(space, booked.reservationId(), ana);
        assertThat(none.reason()).isEqualTo("no_forecast");
        assertThat(none.items()).isEmpty();
        assertThat(none.currentSeverity()).isNull();
    }
}
