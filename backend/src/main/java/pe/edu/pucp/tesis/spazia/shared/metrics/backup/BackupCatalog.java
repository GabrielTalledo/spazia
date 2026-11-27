package pe.edu.pucp.tesis.spazia.shared.metrics.backup;

import java.time.Instant;
import java.util.Optional;

/**
 * Lo que se ve de los volcados en su depósito (DLT-008, ADR-0017): el más reciente de un prefijo, cuántos se conservan y el estado de
 * su réplica fuera de la cuenta (DAT-01). Sin depósito configurado rige {@link #none()} y el estado queda «missing», nunca «ok».
 */
interface BackupCatalog {

    /** Volcado más reciente de un prefijo; {@code replication} es el estado de réplica de S3 o {@code null} si no se replica. */
    record Listing(Instant lastAt, Long sizeBytes, int retained, String replication) {}

    Optional<Listing> latest(String prefix);

    /** Instante del último volcado fallido que dejó su marca el script de la orden programada. */
    Optional<Instant> lastFailure();

    static BackupCatalog none() {
        return new BackupCatalog() {
            @Override
            public Optional<Listing> latest(String prefix) {
                return Optional.empty();
            }

            @Override
            public Optional<Instant> lastFailure() {
                return Optional.empty();
            }
        };
    }
}
