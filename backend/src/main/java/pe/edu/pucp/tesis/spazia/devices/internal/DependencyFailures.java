package pe.edu.pucp.tesis.spazia.devices.internal;

import java.net.ConnectException;
import java.sql.SQLException;
import java.sql.SQLNonTransientConnectionException;
import java.util.Set;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.CannotGetJdbcConnectionException;
import org.springframework.transaction.CannotCreateTransactionException;
import software.amazon.awssdk.core.exception.SdkClientException;

/**
 * Distingue «dependencia caída» (cuenta para el circuito, R14) de un error de procesamiento del mensaje, que se reintenta hasta
 * 5 recibos y pasa a la cola de fallidos (decisión 3 del lote, 03 D-05). Si la cadena trae un {@code SQLState}, decide él: solo la
 * conexión (08), la falta de recursos del servidor (53), su apagado o arranque (57P01 a 57P03) y la E/S del sistema (58) son
 * dependencia. Una restricción, un dato inválido (22, 23), un límite del programa (54), un tiempo de sentencia (57014) o un
 * bloqueo (40) dependen del mensaje y no abren el circuito, aunque Spring los traduzca como falla de recurso. Sin {@code SQLState},
 * decide el tipo de la excepción.
 */
final class DependencyFailures {

    private static final Set<String> SERVER_DOWN = Set.of("57P01", "57P02", "57P03");

    private DependencyFailures() {
    }

    static boolean isDependencyFailure(Throwable error) {
        String state = firstSqlState(error);
        if (state != null) {
            return state.startsWith("08") || state.startsWith("53") || state.startsWith("58") || SERVER_DOWN.contains(state);
        }
        for (Throwable t = error; t != null; t = next(t)) {
            if (t instanceof CannotGetJdbcConnectionException
                    || t instanceof CannotCreateTransactionException
                    || t instanceof DataAccessResourceFailureException
                    || t instanceof SQLNonTransientConnectionException
                    || t instanceof ConnectException
                    || t instanceof SdkClientException) {
                return true;
            }
        }
        return false;
    }

    private static String firstSqlState(Throwable error) {
        for (Throwable t = error; t != null; t = next(t)) {
            if (t instanceof SQLException sql && sql.getSQLState() != null && sql.getSQLState().length() == 5) {
                return sql.getSQLState();
            }
        }
        return null;
    }

    private static Throwable next(Throwable t) {
        return t.getCause() == t ? null : t.getCause();
    }
}
