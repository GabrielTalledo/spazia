package pe.edu.pucp.tesis.spazia.identity.internal.switches;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import pe.edu.pucp.tesis.spazia.identity.FeatureSwitch;
import pe.edu.pucp.tesis.spazia.identity.FeatureSwitchChanged;
import pe.edu.pucp.tesis.spazia.identity.FeatureSwitches;
import pe.edu.pucp.tesis.spazia.identity.api.query.FeatureSwitchWriter;
import pe.edu.pucp.tesis.spazia.shared.AuditRequested;

/** Interruptores de funciones (FE-84, SPEC-019 R9): fuente única en la base y caché corta por réplica, sin desplegar. */
@Service
class FeatureSwitchService implements FeatureSwitches, FeatureSwitchWriter {

    private record Cached(boolean enabled, Instant until) {
    }

    private final JdbcClient jdbc;
    private final ApplicationEventPublisher events;
    private final Clock clock;
    private final Duration ttl;
    private final Map<String, Cached> cache = new ConcurrentHashMap<>();

    FeatureSwitchService(JdbcClient jdbc, ApplicationEventPublisher events, Clock clock,
            @Value("${spazia.identity.switch-cache:5s}") Duration ttl) {
        this.jdbc = jdbc;
        this.events = events;
        this.clock = clock;
        this.ttl = ttl.compareTo(Duration.ofSeconds(5)) > 0 ? Duration.ofSeconds(5) : ttl;
    }

    @Override
    public boolean isEnabled(FeatureSwitch key) {
        boolean own = own(key.code());
        // Los interruptores de IA específicos dependen además del general.
        return key != FeatureSwitch.AI && key.code().startsWith("ai_") ? own && own(FeatureSwitch.AI.code()) : own;
    }

    private boolean own(String code) {
        Instant now = clock.instant();
        Cached cached = cache.get(code);
        if (cached != null && cached.until().isAfter(now)) {
            return cached.enabled();
        }
        boolean enabled = jdbc.sql("SELECT enabled FROM feature_switch WHERE switch_key = ?").param(code)
                .query(Boolean.class).optional().orElse(false);
        cache.put(code, new Cached(enabled, now.plus(ttl)));
        return enabled;
    }

    @Override
    @Transactional
    public void set(FeatureSwitch key, boolean enabled, UUID changedBy) {
        Instant now = clock.instant();
        int changed = jdbc.sql("""
                        UPDATE feature_switch SET enabled = ?, updated_at = ?, updated_by = ?
                        WHERE switch_key = ? AND enabled <> ?""")
                .param(enabled).param(Timestamp.from(now)).param(changedBy).param(key.code()).param(enabled).update();
        cache.clear();
        if (changed == 1) {
            events.publishEvent(new AuditRequested("identity.feature_switch_changed", "feature_switch", null, null, changedBy,
                    Map.of("key", key.code(), "enabled", enabled)));
            events.publishEvent(new FeatureSwitchChanged(key, enabled, changedBy, now));
        }
    }

    List<Map<String, Object>> all() {
        return jdbc.sql("""
                        SELECT f.switch_key, f.enabled, f.updated_at, u.display_name FROM feature_switch f
                        LEFT JOIN app_user u ON u.app_user_id = f.updated_by ORDER BY f.switch_key""")
                .query((rs, i) -> {
                    String key = rs.getString(1);
                    boolean enabled = rs.getBoolean(2);
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("switch_key", key);
                    m.put("enabled", enabled);
                    m.put("effective", enabled && (!key.startsWith("ai_") || own("ai")));
                    m.put("updated_at", rs.getTimestamp(3).toInstant().toString());
                    if (rs.getString(4) != null) {
                        m.put("updated_by_name", rs.getString(4));
                    }
                    return m;
                }).list();
    }
}
