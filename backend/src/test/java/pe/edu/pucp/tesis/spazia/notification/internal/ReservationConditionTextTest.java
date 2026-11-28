package pe.edu.pucp.tesis.spazia.notification.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.ObjectProvider;
import pe.edu.pucp.tesis.spazia.booking.ExpectedCondition;
import pe.edu.pucp.tesis.spazia.booking.ExpectedConditionSource;

/** La condición esperada del correo de reserva es de confort, en sus cinco niveles (SPEC-021 R9, FE-01). */
class ReservationConditionTextTest {

    @ParameterizedTest
    @CsvSource(nullValues = "-", value = {"low,Baja", "moderate,Moderada", "high,Alta", "very_high,Muy alta", "extreme,Extrema",
            "-,Sin datos suficientes todavía"})
    @DisplayName("Correo de reserva: cada nivel de confort tiene su rótulo y solo sin dato lo dice")
    @SuppressWarnings("unchecked")
    void comfortLevels(String level, String text) {
        ExpectedConditionSource source = mock(ExpectedConditionSource.class);
        when(source.expected(any(), any(), any())).thenReturn(new ExpectedCondition(level, "hourly_profile", 6));
        ObjectProvider<ExpectedConditionSource> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(source);
        RecipientQueries recipients = mock(RecipientQueries.class);
        when(recipients.spaceName(any())).thenReturn("Losa");
        ReservationNotifications notifications = new ReservationNotifications(null, null, recipients, provider, null,
                Clock.systemUTC(), "22:00", "07:00");

        Instant from = Instant.parse("2031-03-04T15:00:00Z");
        List<List<String>> rows = notifications.details(UUID.randomUUID(), from, from.plusSeconds(3600), 4);

        assertThat(rows).filteredOn(r -> "Condición esperada".equals(r.get(0))).extracting(r -> r.get(1)).containsExactly(text);
    }
}
