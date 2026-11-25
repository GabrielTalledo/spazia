package pe.edu.pucp.tesis.spazia.occupancy.internal;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Component;
import pe.edu.pucp.tesis.spazia.devices.HandlerResult;
import pe.edu.pucp.tesis.spazia.devices.ModelCatalog;
import pe.edu.pucp.tesis.spazia.devices.NodeMessage;
import pe.edu.pucp.tesis.spazia.devices.NodeMessageHandler;
import pe.edu.pucp.tesis.spazia.devices.RejectReason;
import pe.edu.pucp.tesis.spazia.space.SpaceDirectory;
import tools.jackson.databind.JsonNode;

/**
 * Entrega de {@code occupancy} (modules.md §4, 02 §8.5): cada conteo de una zona del espacio se guarda con AP-06 y la regla de 120 s
 * (INV-02, DLT-023) y, si la fila se creó o reemplazó, se recalculan su hora y su día con {@code n_valid}/{@code n_expected} (INV-18).
 * Un conteo nulo solo llega con {@code skipped} o {@code error} (el esquema lo exige) y nunca se guarda como 0 (INV-03).
 */
@Component
class OccupancyHandler implements NodeMessageHandler {

    private final OccupancyStore store;
    private final SpaceDirectory spaces;
    private final ModelCatalog models;
    private final Clock clock;

    OccupancyHandler(OccupancyStore store, SpaceDirectory spaces, ModelCatalog models, Clock clock) {
        this.store = store;
        this.spaces = spaces;
        this.models = models;
        this.clock = clock;
    }

    @Override
    public String kind() {
        return "occupancy";
    }

    @Override
    public HandlerResult handle(NodeMessage m) {
        ZoneId zone = spaces.timezone(m.spaceId());
        Instant now = clock.instant();
        List<RejectReason> rejected = new ArrayList<>();
        Set<OccupancyStore.Bucket> touched = new LinkedHashSet<>();
        int created = 0;
        int replaced = 0;
        int duplicates = 0;
        Instant newest = null;
        for (JsonNode c : m.body().path("counts")) {
            UUID zoneId = UUID.fromString(c.path("zone_id").asString());
            if (!spaces.zoneBelongs(m.spaceId(), zoneId)) {
                // Zona de otro espacio o inexistente: se descarta ese conteo y no los demás [SUPUESTO: motivo schema_invalid].
                rejected.add(RejectReason.SCHEMA_INVALID);
                continue;
            }
            Instant ts = Instant.parse(c.path("ts").asString());
            newest = newest == null || ts.isAfter(newest) ? ts : newest;
            UUID model = models.modelVersionId(text(c.get("model_version"))).orElse(null);
            switch (store.upsert(m, zoneId, ts, c, model, m.tsSkewed(ts), now)) {
                case CREATED -> created++;
                case REPLACED -> replaced++;
                case DUPLICATE -> {
                    duplicates++;
                    continue;
                }
            }
            touched.add(new OccupancyStore.Bucket(zoneId, ts.truncatedTo(ChronoUnit.HOURS), LocalDate.ofInstant(ts, zone)));
        }
        Set<OccupancyStore.Bucket> days = new LinkedHashSet<>();
        for (OccupancyStore.Bucket b : touched) {
            store.recomputeHour(m.spaceId(), b.zoneId(), b.hour(), now);
            days.add(new OccupancyStore.Bucket(b.zoneId(), null, b.day()));
        }
        for (OccupancyStore.Bucket b : days) {
            store.recomputeDay(m.spaceId(), b.zoneId(), b.day(), zone, now);
        }
        return new HandlerResult(created, replaced, duplicates, newest != null && m.live(newest), rejected);
    }

    private static String text(JsonNode n) {
        return n == null || n.isNull() ? null : n.asString();
    }
}
