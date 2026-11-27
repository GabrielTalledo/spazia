package pe.edu.pucp.tesis.spazia.notification.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import pe.edu.pucp.tesis.spazia.reporting.ReportReady;

/** F-05, FE-73, CP-11: un reporte listo avisa una vez por persona y canal; el correo exige consentimiento. */
@SpringBootTest
class ReportNoticeTest {

    @Autowired
    JdbcClient jdbc;

    @Autowired
    NotificationPlanner planner;

    @Test
    @DisplayName("Reporte listo: aviso en la plataforma para admin y operador del espacio, correo solo con consentimiento, sin duplicar")
    void reportReadyNotifiesOnce() {
        NotificationFixture fx = new NotificationFixture(jdbc);
        UUID space = fx.space();
        UUID mailer = fx.person("operator", space);
        UUID quiet = fx.person("operator", space);
        UUID outsider = fx.person("operator");
        Instant t0 = NotificationFixture.futureDay(10, 0);
        fx.consent(mailer, true, t0.minusSeconds(60));
        jdbc.sql("INSERT INTO channel_preference (app_user_id, preferred_channel) VALUES (?, 'email')").param(mailer).update();
        UUID report = UUID.randomUUID();
        ReportReady e = new ReportReady(space, report, "weekly", LocalDate.of(2031, 1, 1), LocalDate.of(2031, 1, 7), "pdf", "task",
                UUID.randomUUID(), "/api/v1/spaces/x/reports/" + report + "/download");
        planner.onReport(e, t0);
        planner.onReport(e, t0);
        assertThat(count(report, mailer, "platform")).isEqualTo(1);
        assertThat(count(report, mailer, "email")).isEqualTo(1);
        assertThat(count(report, quiet, "platform")).isEqualTo(1);
        assertThat(count(report, quiet, "email")).isZero();
        assertThat(count(report, outsider, "platform")).isZero();
    }

    private int count(UUID source, UUID person, String channel) {
        return jdbc.sql("SELECT count(*) FROM notification WHERE source_kind = 'report' AND source_id = ? AND recipient_id = ? AND channel = ?")
                .param(source).param(person).param(channel).query(Integer.class).single();
    }
}
