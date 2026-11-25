package pe.edu.pucp.tesis.spazia.devices.internal;

import java.net.ConnectException;
import java.sql.SQLNonTransientConnectionException;
import java.sql.SQLTransientException;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.CannotGetJdbcConnectionException;
import org.springframework.transaction.CannotCreateTransactionException;
import software.amazon.awssdk.core.exception.SdkClientException;

/** Distingue «dependencia caída» (cuenta para el circuito, R14) de un error de procesamiento del mensaje (se reintenta hasta 5 recibos). */
final class DependencyFailures {

    private DependencyFailures() {
    }

    static boolean isDependencyFailure(Throwable error) {
        for (Throwable t = error; t != null; t = t.getCause() == t ? null : t.getCause()) {
            if (t instanceof CannotGetJdbcConnectionException
                    || t instanceof CannotCreateTransactionException
                    || t instanceof DataAccessResourceFailureException
                    || t instanceof SQLTransientException
                    || t instanceof SQLNonTransientConnectionException
                    || t instanceof ConnectException
                    || t instanceof SdkClientException) {
                return true;
            }
        }
        return false;
    }
}
