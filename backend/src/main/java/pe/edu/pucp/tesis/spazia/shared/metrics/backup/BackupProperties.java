package pe.edu.pucp.tesis.spazia.shared.metrics.backup;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Configuración del estado del respaldo (FE-97): depósito y región los fija cloud-init (SPAZIA_BACKUP_*); la ventana de recuperación a
 * un instante es la retención declarada en la IaC (DLT-041) y {@code offsiteEnabled} indica si hay copia fuera de la cuenta (DAT-01).
 */
@ConfigurationProperties("spazia.backup")
record BackupProperties(String bucket, String region, Integer pitrWindowDays, boolean offsiteEnabled) {

    boolean configured() {
        return bucket != null && !bucket.isBlank();
    }
}
