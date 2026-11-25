package pe.edu.pucp.tesis.spazia.telemetry.internal;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Component;
import pe.edu.pucp.tesis.spazia.devices.HandlerResult;
import pe.edu.pucp.tesis.spazia.devices.NodeMessage;
import pe.edu.pucp.tesis.spazia.devices.NodeMessageHandler;
import pe.edu.pucp.tesis.spazia.devices.RejectReason;
import pe.edu.pucp.tesis.spazia.shared.LiveStateNotifier;
import pe.edu.pucp.tesis.spazia.shared.SeriesCache;
import pe.edu.pucp.tesis.spazia.space.EnabledVariable;
import pe.edu.pucp.tesis.spazia.space.SpaceDirectory;
import tools.jackson.databind.JsonNode;

/**
 * Entrega de {@code readings} (modules.md §4, SPEC-006 R12, R13, R15 a R17): cada variable de cada minuto se valida contra el catálogo
 * del espacio (descarte por variable), se guarda con AP-06 y la regla de 120 s, y solo si la fila se creó o reemplazó se recalculan
 * su hora y su día (SD-07, DLT-008, INV-18). Corre en la transacción del mensaje, con {@code space_state} monótono (X-04) y el
 * aviso en vivo solo si el mensaje sale en vivo (R15: {@code backfill} actualiza el estado pero no avisa).
 */
@Component
class ReadingsHandler implements NodeMessageHandler {

    private final ReadingStore store;
    private final SpaceStateStore states;
    private final LiveStateNotifier notifier;
    private final SpaceDirectory spaces;
    private final Clock clock;
    private final SeriesCache cache;

    ReadingsHandler(ReadingStore store, SpaceStateStore states, LiveStateNotifier notifier, SpaceDirectory spaces, Clock clock,
                    SeriesCache cache) {
        this.cache = cache;
        this.store = store;
        this.states = states;
        this.notifier = notifier;
        this.spaces = spaces;
        this.clock = clock;
    }

    @Override
    public String kind() {
        return "readings";
    }

    @Override
    public HandlerResult handle(NodeMessage m) {
        Map<String, EnabledVariable> enabled = spaces.enabledVariables(m.spaceId());
        ZoneId zone = spaces.timezone(m.spaceId());
        Instant now = clock.instant();
        List<RejectReason> rejected = new ArrayList<>();
        Set<ReadingStore.Bucket> touched = new LinkedHashSet<>();
        int created = 0;
        int replaced = 0;
        int duplicates = 0;
        Instant newest = null;
        Instant stateVersion = null;
        for (JsonNode minute : m.body().path("readings")) {
            Instant ts = Instant.parse(minute.path("ts").asString());
            newest = newest == null || ts.isAfter(newest) ? ts : newest;
            boolean skewed = m.tsSkewed(ts);
            for (Map.Entry<String, JsonNode> value : minute.path("values").properties()) {
                EnabledVariable variable = enabled.get(value.getKey());
                if (variable == null) {
                    rejected.add(RejectReason.VARIABLE_NOT_ENABLED);
                    continue;
                }
                ReadingStore.Minute row = minute(value.getValue(), ts, skewed);
                if (!inRange(row, variable)) {
                    rejected.add(RejectReason.VALUE_OUT_OF_RANGE);
                    continue;
                }
                ReadingStore.Outcome outcome = store.upsert(m, variable.variableId(), row, now);
                switch (outcome) {
                    case CREATED -> created++;
                    case REPLACED -> replaced++;
                    case DUPLICATE -> {
                        duplicates++;
                        continue;
                    }
                }
                Instant changed = states.apply(m.spaceId(), variable.variableId(), row, outcome == ReadingStore.Outcome.REPLACED, now)
                        .orElse(null);
                stateVersion = changed == null ? stateVersion : changed;
                touched.add(new ReadingStore.Bucket(variable.variableId(), ts.truncatedTo(ChronoUnit.HOURS),
                        LocalDate.ofInstant(ts, zone)));
            }
        }
        recompute(m, touched, zone, now);
        cache.invalidate(m.spaceId());
        boolean live = newest != null && m.live(newest);
        if (live && stateVersion != null) {
            notifier.stateChanged(m.spaceId(), stateVersion);
        }
        return new HandlerResult(created, replaced, duplicates, live, rejected);
    }

    private void recompute(NodeMessage m, Set<ReadingStore.Bucket> touched, ZoneId zone, Instant now) {
        Set<ReadingStore.Bucket> days = new LinkedHashSet<>();
        for (ReadingStore.Bucket b : touched) {
            store.recomputeHour(m.spaceId(), b.variableId(), b.hour(), now);
            days.add(new ReadingStore.Bucket(b.variableId(), null, b.day()));
        }
        for (ReadingStore.Bucket b : days) {
            store.recomputeDay(m.spaceId(), b.variableId(), b.day(), zone, now);
        }
    }

    /** Un nulo nunca se convierte en 0 (INV-03): con {@code n = 0} la fila queda con medidas nulas, marca de falta del nodo. */
    private static ReadingStore.Minute minute(JsonNode stat, Instant ts, boolean skewed) {
        int n = stat.path("n").asInt();
        return n == 0
                ? new ReadingStore.Minute(ts, null, null, null, 0, skewed)
                : new ReadingStore.Minute(ts, stat.get("mean").asDouble(), stat.get("min").asDouble(), stat.get("max").asDouble(), n,
                        skewed);
    }

    private static boolean inRange(ReadingStore.Minute r, EnabledVariable v) {
        return r.n() == 0 || (v.inRange(r.mean()) && v.inRange(r.min()) && v.inRange(r.max()));
    }
}
