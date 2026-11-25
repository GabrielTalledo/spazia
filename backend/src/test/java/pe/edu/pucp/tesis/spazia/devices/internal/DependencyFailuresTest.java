package pe.edu.pucp.tesis.spazia.devices.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.SQLException;
import java.sql.SQLTransientConnectionException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.jdbc.CannotGetJdbcConnectionException;

/** Decisión 3 / R14: solo la base caída abre el circuito; un error persistente del mensaje agota sus 5 recibos y va a fallidos. */
class DependencyFailuresTest {

    private static SQLException sql(String state) {
        return new SQLException("falla", state);
    }

    @Test
    @DisplayName("R14: conexión perdida, servidor sin recursos o apagándose y pool agotado cuentan como dependencia caída")
    void r14ConnectionAndServerFailuresOpenTheCircuit() {
        assertThat(DependencyFailures.isDependencyFailure(new DataAccessResourceFailureException("x", sql("08006")))).isTrue();
        assertThat(DependencyFailures.isDependencyFailure(new DataAccessResourceFailureException("x", sql("53300")))).isTrue();
        assertThat(DependencyFailures.isDependencyFailure(new DataAccessResourceFailureException("x", sql("57P01")))).isTrue();
        assertThat(DependencyFailures.isDependencyFailure(
                new CannotGetJdbcConnectionException("x", new SQLTransientConnectionException("pool", "08001")))).isTrue();
        assertThat(DependencyFailures.isDependencyFailure(new CannotGetJdbcConnectionException("x"))).isTrue();
    }

    @Test
    @DisplayName("Decisión 3: restricción violada, dato inválido, límite del programa y tiempo de sentencia no abren el circuito")
    void decision3PersistentMessageErrorsGoToDeadLetterQueue() {
        assertThat(DependencyFailures.isDependencyFailure(new DataIntegrityViolationException("x", sql("23505")))).isFalse();
        assertThat(DependencyFailures.isDependencyFailure(new DataIntegrityViolationException("x", sql("22003")))).isFalse();
        // Spring traduce las clases 54 y 57 como falla de recurso; dependen del mensaje, no de la base.
        assertThat(DependencyFailures.isDependencyFailure(new DataAccessResourceFailureException("x", sql("54000")))).isFalse();
        assertThat(DependencyFailures.isDependencyFailure(new QueryTimeoutException("x", sql("57014")))).isFalse();
        assertThat(DependencyFailures.isDependencyFailure(new IllegalStateException("sin manejador"))).isFalse();
    }
}
