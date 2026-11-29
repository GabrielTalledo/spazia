package pe.edu.pucp.tesis.spazia.operations.internal.assets;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import pe.edu.pucp.tesis.spazia.audit.AuditTrail;
import pe.edu.pucp.tesis.spazia.operations.internal.board.BoardException;

/**
 * Alta y edición de activos (FE-26; SPEC-030 R1, R4): la fila y su auditoría van en la misma transacción; el nombre repetido en el
 * espacio es 409 {@code asset_name_taken}. Los activos no se borran: se retiran, y así conservan su historial de tareas.
 */
@Component
public class AssetService {

    private final AssetStore store;
    private final AuditTrail audit;
    private final Clock clock;

    AssetService(AssetStore store, AuditTrail audit, Clock clock) {
        this.store = store;
        this.audit = audit;
        this.clock = clock;
    }

    @Transactional
    public AssetStore.Row create(AssetStore.Row row, UUID actorId) {
        try {
            store.insert(row, actorId);
        } catch (DuplicateKeyException e) {
            throw nameTaken();
        }
        audit.user("operations.asset.created", "asset", row.assetId(), row.spaceId(), actorId,
                Map.of("kind", row.kind(), "status", row.status()));
        return store.find(row.spaceId(), row.assetId()).orElseThrow();
    }

    @Transactional
    public AssetStore.Row update(AssetStore.Row before, AssetStore.Row after, UUID actorId) {
        try {
            store.update(after);
        } catch (DuplicateKeyException e) {
            throw nameTaken();
        }
        audit.user("operations.asset.updated", "asset", after.assetId(), after.spaceId(), actorId, changes(before, after));
        return store.find(after.spaceId(), after.assetId()).orElseThrow();
    }

    /** Qué campos cambiaron, sin copiar textos libres a la auditoría; tipo y estado sí, porque son valores cerrados. */
    private static Map<String, Object> changes(AssetStore.Row a, AssetStore.Row b) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("name_changed", !Objects.equals(a.name(), b.name()));
        m.put("kind", b.kind());
        m.put("serial_changed", !Objects.equals(a.serial(), b.serial()));
        m.put("installed_on_changed", !Objects.equals(a.installedOn(), b.installedOn()));
        m.put("location_note_changed", !Objects.equals(a.locationNote(), b.locationNote()));
        m.put("status", b.status());
        return m;
    }

    private static BoardException nameTaken() {
        return BoardException.conflict("asset_name_taken", "Ya hay un activo con ese nombre en este espacio.");
    }

    /** Fila nueva con identificador propio; las fechas reales las pone la base. */
    AssetStore.Row fresh(UUID spaceId, String name, String kind, String serial, LocalDate installedOn, String locationNote,
                         String status) {
        Instant now = clock.instant();
        return new AssetStore.Row(UUID.randomUUID(), spaceId, name, kind, serial, installedOn, locationNote, status, now, now);
    }
}
