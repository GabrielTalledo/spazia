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
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import pe.edu.pucp.tesis.spazia.occupancy.OccupancyLevelChanged;
import pe.edu.pucp.tesis.spazia.devices.HandlerResult;
import pe.edu.pucp.tesis.spazia.devices.ModelCatalog;
import pe.edu.pucp.tesis.spazia.devices.NodeMessage;
import pe.edu.pucp.tesis.spazia.devices.NodeMessageHandler;
import pe.edu.pucp.tesis.spazia.devices.RejectReason;
import pe.edu.pucp.tesis.spazia.shared.LiveStateNotifier;
import pe.edu.pucp.tesis.spazia.shared.SeriesCache;
import pe.edu.pucp.tesis.spazia.space.SpaceDirectory;
import pe.edu.pucp.tesis.spazia.space.SpaceProfile;
import tools.jackson.databind.JsonNode;

/**
 * Entrega de {@code occupancy} (modules.md §4, 02 §8.5): cada conteo de una zona del espacio se guarda con AP-06 y la regla de 120 s
 * (INV-02, DLT-023) y, si la fila se creó o reemplazó, se recalculan su hora y su día con {@code n_valid}/{@code n_expected} (INV-18).
 * Un conteo nulo solo llega con {@code skipped} o {@code error} (el esquema lo exige) y nunca se guarda como 0 (INV-03); su nivel
 * queda nulo. El nivel de los demás se calcula con histéresis (RF-14, R23) y su cambio, solo en mensajes en vivo, se publica como {@code OccupancyLevelChanged}; todo conteo en vivo avisa a los clientes SSE.
 */
@Component
class OccupancyHandler implements NodeMessageHandler {

    private final OccupancyStore store;
    private final SpaceDirectory spaces;
    private final ModelCatalog models;
    private final Clock clock;
    private final ApplicationEventPublisher events;
    private final SeriesCache cache;
    private final LiveStateNotifier notifier;

    OccupancyHandler(OccupancyStore store, SpaceDirectory spaces, ModelCatalog models, Clock clock, ApplicationEventPublisher events,
                     SeriesCache cache, LiveStateNotifier notifier) {
        this.notifier = notifier;
        this.cache = cache;
        this.events = events;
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
        OccupancyLevels.Thresholds limits = null;
        int created = 0;
        int replaced = 0;
        int duplicates = 0;
        Instant newest = null;
        boolean changedLive = false;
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
            String previous = null;
            String level = null;
            if (!c.path("count").isNull() && !c.path("count").isMissingNode()) {
                if (limits == null) {
                    limits = thresholds(m.spaceId());
                }
                previous = store.previousLevel(m.spaceId(), zoneId, ts);
                level = OccupancyLevels.next(previous, c.path("count").asInt(), limits);
            }
            switch (store.upsert(m, zoneId, ts, c, model, m.tsSkewed(ts), now, level)) {
                case CREATED -> created++;
                case REPLACED -> replaced++;
                case DUPLICATE -> {
                    duplicates++;
                    continue;
                }
            }
            boolean live = m.live(ts);
            changedLive |= live;
            if (live && previous != null && !previous.equals(level)) {
                events.publishEvent(new OccupancyLevelChanged(m.spaceId(), zoneId, ts, previous, level));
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
        cache.invalidate(m.spaceId());
        if (changedLive) {
            notifier.stateChanged(m.spaceId(), now);
        }
        return new HandlerResult(created, replaced, duplicates, newest != null && m.live(newest), rejected);
    }

    /** Capacidad y umbrales del espacio por la API pública de {@code space}; la capacidad es la del espacio [SUPUESTO del lote]. */
    private OccupancyLevels.Thresholds thresholds(UUID space) {
        SpaceProfile p = spaces.profile(space).orElseThrow();
        return new OccupancyLevels.Thresholds(p.capacity(), p.occupancyLow(), p.occupancyHigh(), p.occupancyHysteresis());
    }

    private static String text(JsonNode n) {
        return n == null || n.isNull() ? null : n.asString();
    }
}
