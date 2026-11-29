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
import org.junit.jupiter.api.Test;
import pe.edu.pucp.tesis.spazia.booking.ReservationCancelled;
import pe.edu.pucp.tesis.spazia.booking.ReservationCancelled.CancelledBy;

/** El aviso de cancelación dice quién canceló y el motivo escrito, sin identificadores internos (SPEC-028 T-23, SPEC-021 R9). */
class ReservationCancelledNoticeTest {

    private static List<String> motive(ReservationNotifications n, CancelledBy by, String reason) {
        Instant from = Instant.parse("2031-03-04T15:00:00Z");
        UUID reservation = UUID.randomUUID();
        ReservationCancelled e = new ReservationCancelled(UUID.randomUUID(), reservation, UUID.randomUUID(), UUID.randomUUID(), from,
                from.plusSeconds(3600), by, reason, from.minusSeconds(7200));
        List<List<String>> rows = n.cancelledRows(e);
        assertThat(rows.toString()).doesNotContain(reservation.toString());
        return rows.stream().filter(r -> "Motivo".equals(r.get(0))).map(r -> r.get(1)).toList();
    }

    @Test
    @DisplayName("Cancelación por el personal: el aviso incluye el motivo escrito; sin motivo, solo quién canceló")
    void noticeCarriesTheWrittenReason() {
        RecipientQueries recipients = mock(RecipientQueries.class);
        when(recipients.spaceName(any())).thenReturn("Losa");
        ReservationNotifications n = new ReservationNotifications(null, null, recipients, null, null, Clock.systemUTC(), "22:00",
                "07:00");

        assertThat(motive(n, CancelledBy.OPERATOR, "  Mantenimiento del drenaje  "))
                .containsExactly("La canceló el personal del espacio: Mantenimiento del drenaje");
        assertThat(motive(n, CancelledBy.USER, null)).containsExactly("La cancelaste tú");
        assertThat(motive(n, CancelledBy.SYSTEM, " ")).containsExactly("Se liberó automáticamente");
    }
}
