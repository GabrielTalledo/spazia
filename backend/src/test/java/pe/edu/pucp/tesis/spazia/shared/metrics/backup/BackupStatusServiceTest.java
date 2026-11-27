package pe.edu.pucp.tesis.spazia.shared.metrics.backup;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** FE-97, DLT-008, DAT-01: el estado del respaldo no se declara «ok» sin un volcado reciente ni una réplica completada. */
class BackupStatusServiceTest {

    private static final Instant NOW = Instant.parse("2026-11-26T12:00:00Z");
    private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);

    private static BackupCatalog catalog(BackupCatalog.Listing daily, BackupCatalog.Listing weekly, Instant failure) {
        return new BackupCatalog() {
            @Override
            public Optional<Listing> latest(String prefix) {
                return Optional.ofNullable(prefix.startsWith("daily") ? daily : weekly);
            }

            @Override
            public Optional<Instant> lastFailure() {
                return Optional.ofNullable(failure);
            }
        };
    }

    private BackupStatusService service(BackupCatalog catalog, boolean offsite) {
        BackupDrillStore drills = mock(BackupDrillStore.class);
        when(drills.latest()).thenReturn(Optional.empty());
        return new BackupStatusService(catalog, drills, new BackupProperties("tesis-spazia-prod-backups", "us-east-1", 1, offsite), clock);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> part(Map<String, Object> status, String key) {
        return (Map<String, Object>) status.get(key);
    }

    @Test
    @DisplayName("Sin depósito ni volcados: todo «missing», sin fechas ni tamaños inventados (INV-03)")
    void emptyCatalogIsMissing() {
        var status = service(BackupCatalog.none(), false).status();

        assertThat(part(status, "daily")).containsEntry("status", "missing").containsEntry("last_at", null);
        assertThat(part(status, "weekly")).containsEntry("status", "missing");
        assertThat(part(status, "offsite")).containsEntry("status", "missing");
        assertThat(status).containsEntry("pitr_window_days", 1).containsEntry("pitr_latest_restorable", null).containsEntry("last_drill", null);
    }

    @Test
    @DisplayName("Diario de hace 2 h y semanal de hace 3 días: «ok» con tamaño y copias conservadas")
    void recentDumpsAreOk() {
        var daily = new BackupCatalog.Listing(NOW.minus(Duration.ofHours(2)), 1024L, 7, null);
        var weekly = new BackupCatalog.Listing(NOW.minus(Duration.ofDays(3)), 900L, 4, null);
        var status = service(catalog(daily, weekly, null), false).status();

        assertThat(part(status, "daily")).containsEntry("status", "ok").containsEntry("size_bytes", 1024L).containsEntry("retained", 7L);
        assertThat(part(status, "weekly")).containsEntry("status", "ok").containsEntry("retained", 4L);
    }

    @Test
    @DisplayName("Diario de hace 30 h es «late»; semanal de hace 9 días también")
    void oldDumpsAreLate() {
        var daily = new BackupCatalog.Listing(NOW.minus(Duration.ofHours(30)), 1L, 1, null);
        var weekly = new BackupCatalog.Listing(NOW.minus(Duration.ofDays(9)), 1L, 1, null);
        var status = service(catalog(daily, weekly, null), false).status();

        assertThat(part(status, "daily")).containsEntry("status", "late");
        assertThat(part(status, "weekly")).containsEntry("status", "late");
    }

    @Test
    @DisplayName("Un fallo marcado después del último diario lo deja en «failed»; uno anterior no")
    void failureAfterLastDumpIsFailed() {
        var daily = new BackupCatalog.Listing(NOW.minus(Duration.ofHours(5)), 1L, 1, null);
        assertThat(part(service(catalog(daily, null, NOW.minus(Duration.ofHours(1))), false).status(), "daily"))
                .containsEntry("status", "failed");
        assertThat(part(service(catalog(daily, null, NOW.minus(Duration.ofHours(9))), false).status(), "daily"))
                .containsEntry("status", "ok");
    }

    @Test
    @DisplayName("DAT-01: la copia externa sigue el estado de réplica del último diario y sin destino queda «missing»")
    void offsiteFollowsReplication() {
        var completed = new BackupCatalog.Listing(NOW.minus(Duration.ofHours(2)), 10L, 1, "COMPLETED");
        var failed = new BackupCatalog.Listing(NOW.minus(Duration.ofHours(2)), 10L, 1, "FAILED");

        assertThat(part(service(catalog(completed, null, null), true).status(), "offsite")).containsEntry("status", "ok")
                .containsEntry("size_bytes", 10L);
        assertThat(part(service(catalog(failed, null, null), true).status(), "offsite")).containsEntry("status", "failed")
                .containsEntry("last_at", null);
        assertThat(part(service(catalog(completed, null, null), false).status(), "offsite")).containsEntry("status", "missing");
    }
}
