package pe.edu.pucp.tesis.spazia.shared.metrics.backup;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import org.springframework.stereotype.Service;

/**
 * Arma {@code BackupStatus} (FE-97, DLT-008): diario «late» pasadas 26 h y semanal pasados 8 días; un fallo marcado después del último
 * volcado diario lo deja en «failed»; la copia externa sigue el estado de réplica del último diario (DAT-01). Sin dato, «missing».
 */
@Service
class BackupStatusService {

    static final Duration DAILY_GRACE = Duration.ofHours(26);
    static final Duration WEEKLY_GRACE = Duration.ofDays(8);

    private final BackupCatalog catalog;
    private final BackupDrillStore drills;
    private final BackupProperties props;
    private final Clock clock;

    BackupStatusService(BackupCatalog catalog, BackupDrillStore drills, BackupProperties props, Clock clock) {
        this.catalog = catalog;
        this.drills = drills;
        this.props = props;
        this.clock = clock;
    }

    Map<String, Object> status() {
        Instant now = clock.instant();
        Optional<BackupCatalog.Listing> daily = catalog.latest("daily/");
        Optional<Instant> failure = catalog.lastFailure();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("daily", artifact(daily, now, DAILY_GRACE, failure));
        out.put("weekly", artifact(catalog.latest("weekly/"), now, WEEKLY_GRACE, Optional.empty()));
        out.put("pitr_window_days", props.pitrWindowDays());
        // [NO VERIFICADO] El último instante restaurable lo da RDS (LatestRestorableTime); el núcleo no consulta RDS y no lo inventa.
        out.put("pitr_latest_restorable", null);
        out.put("offsite", offsite(daily));
        out.put("last_drill", drills.latest().map(BackupDrillStore.Drill::view).orElse(null));
        return out;
    }

    static Map<String, Object> artifact(Optional<BackupCatalog.Listing> listing, Instant now, Duration grace, Optional<Instant> failure) {
        if (listing.isEmpty()) {
            return body(null, failure.isPresent() ? "failed" : "missing", null, null);
        }
        BackupCatalog.Listing l = listing.get();
        String status;
        if (failure.isPresent() && failure.get().isAfter(l.lastAt())) {
            status = "failed";
        } else {
            status = Duration.between(l.lastAt(), now).compareTo(grace) > 0 ? "late" : "ok";
        }
        return body(l.lastAt(), status, l.sizeBytes(), (long) l.retained());
    }

    Map<String, Object> offsite(Optional<BackupCatalog.Listing> daily) {
        if (!props.offsiteEnabled() || daily.isEmpty()) {
            return body(null, "missing", null, null);
        }
        BackupCatalog.Listing l = daily.get();
        String status = switch (l.replication() == null ? "" : l.replication()) {
            case "COMPLETED" -> "ok";
            case "PENDING" -> "late";
            case "FAILED" -> "failed";
            default -> "missing";
        };
        return body("ok".equals(status) ? l.lastAt() : null, status, "ok".equals(status) ? l.sizeBytes() : null, null);
    }

    private static Map<String, Object> body(Instant lastAt, String status, Long size, Long retained) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("last_at", lastAt == null ? null : lastAt.toString());
        out.put("status", status);
        out.put("size_bytes", size);
        out.put("retained", retained);
        return out;
    }
}
