package pe.edu.pucp.tesis.spazia.integration.internal;

import java.sql.Array;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import pe.edu.pucp.tesis.spazia.space.PublicSpaceQuery;

/**
 * Persistencia de los clientes de la API pública (SPEC-022 R1, R2, R9; data-model §3.11): clave por prefijo y hash, alcance por
 * espacio en {@code api_client_space} y uso por hora local en {@code api_client_usage_hour}. Nunca lee ni guarda la clave en claro.
 */
@Component
class ApiClientStore {

    record Row(UUID id, String name, String prefix, Set<String> scopes, int quota, String status, Instant createdAt,
               Instant lastUsedAt, Instant revokedAt, List<UUID> spaceIds) {
    }

    record UsageBucket(Instant hour, int requests, int throttled) {
    }

    private final JdbcClient jdbc;
    private final PublicSpaceQuery spaces;

    ApiClientStore(JdbcClient jdbc, PublicSpaceQuery spaces) {
        this.jdbc = jdbc;
        this.spaces = spaces;
    }

    /** Cliente activo cuya clave coincide; vacío ante clave ausente, mal formada, desconocida o revocada (R3). */
    Optional<PublicClient> authenticate(String key) {
        String prefix = ApiKeys.prefixOf(key);
        if (prefix == null) {
            return Optional.empty();
        }
        // Los espacios van en la misma consulta: pedirlos dentro del mapeo retendría una segunda conexión del pool.
        return jdbc.sql("SELECT api_client_id, key_hash, status, scopes, quota_per_minute, " + SPACES
                        + " FROM api_client c WHERE key_prefix = ?")
                .param(prefix)
                .query((rs, i) -> ApiKeys.matches(key, rs.getBytes(2)) && "active".equals(rs.getString(3))
                        ? new PublicClient(rs.getObject(1, UUID.class), strings(rs.getArray(4)), rs.getInt(5),
                                uuids(rs.getArray(6)))
                        : null)
                .optional().filter(c -> !c.spaceIds().isEmpty());
    }

    /** Suma la petición a la hora local y fija {@code last_used_at} con resolución de un minuto (R9). */
    void recordUse(UUID client, UUID space, boolean throttled, Instant now) {
        jdbc.sql("""
                        INSERT INTO api_client_usage_hour (api_client_id, space_id, hour, requests, throttled)
                        VALUES (?, ?, date_trunc('hour', ?::timestamptz AT TIME ZONE 'America/Lima') AT TIME ZONE 'America/Lima', 1, ?)
                        ON CONFLICT (api_client_id, space_id, hour) DO UPDATE SET
                            requests = api_client_usage_hour.requests + 1,
                            throttled = api_client_usage_hour.throttled + excluded.throttled""")
                .param(client).param(space).param(Timestamp.from(now)).param(throttled ? 1 : 0).update();
        jdbc.sql("""
                        UPDATE api_client SET last_used_at = date_trunc('minute', ?::timestamptz)
                        WHERE api_client_id = ? AND (last_used_at IS NULL OR last_used_at < date_trunc('minute', ?::timestamptz))""")
                .param(Timestamp.from(now)).param(client).param(Timestamp.from(now)).update();
    }

    boolean spaceActive(UUID space) {
        return spaces.isActive(space);
    }

    /** Espacios que existen y no están archivados, de entre los pedidos (R2); lo resuelve el módulo {@code space}. */
    Set<UUID> assignable(List<UUID> wanted) {
        return spaces.assignable(wanted);
    }

    boolean nameTaken(String name) {
        return jdbc.sql("SELECT count(*) FROM api_client WHERE name = ?").param(name).query(Integer.class).single() > 0;
    }

    @Transactional
    void insert(UUID id, String name, UUID owner, ApiKeys.Issued key, Set<String> scopes, int quota, List<UUID> spaces) {
        jdbc.sql("""
                        INSERT INTO api_client (api_client_id, name, owner_id, key_prefix, key_hash, scopes, quota_per_minute, status)
                        VALUES (?, ?, ?, ?, ?, ?::text[], ?, 'active')""")
                .param(id).param(name).param(owner).param(key.prefix()).param(key.hash())
                .param(scopes.toArray(String[]::new)).param(quota).update();
        for (UUID space : spaces) {
            jdbc.sql("INSERT INTO api_client_space (api_client_id, space_id) VALUES (?, ?)").param(id).param(space).update();
        }
    }

    List<Row> list() {
        return jdbc.sql(SELECT + " ORDER BY created_at DESC, api_client_id").query(this::row).list();
    }

    Optional<Row> find(UUID id) {
        return jdbc.sql(SELECT + " WHERE api_client_id = ?").param(id).query(this::row).optional();
    }

    /** Revoca si estaba activo; devuelve falso si ya estaba revocado. */
    boolean revoke(UUID id, Instant now) {
        return jdbc.sql("UPDATE api_client SET status = 'revoked', revoked_at = ? WHERE api_client_id = ? AND status = 'active'")
                .param(Timestamp.from(now)).param(id).update() > 0;
    }

    List<UsageBucket> usage(UUID id, Instant from, Instant to) {
        return jdbc.sql("""
                        SELECT hour, sum(requests)::int, sum(throttled)::int FROM api_client_usage_hour
                        WHERE api_client_id = ? AND hour >= date_trunc('hour', ?::timestamptz) AND hour < ?
                        GROUP BY hour ORDER BY hour""")
                .param(id).param(Timestamp.from(from)).param(Timestamp.from(to))
                .query((rs, i) -> new UsageBucket(rs.getTimestamp(1).toInstant(), rs.getInt(2), rs.getInt(3))).list();
    }

    private static final String SPACES =
            "ARRAY(SELECT s.space_id FROM api_client_space s WHERE s.api_client_id = c.api_client_id ORDER BY s.space_id)";
    private static final String SELECT = "SELECT api_client_id, name, key_prefix, scopes, quota_per_minute, status, created_at, "
            + "last_used_at, revoked_at, " + SPACES + " FROM api_client c";

    private Row row(ResultSet rs, int i) throws SQLException {
        UUID id = rs.getObject(1, UUID.class);
        return new Row(id, rs.getString(2), rs.getString(3), strings(rs.getArray(4)), rs.getInt(5), rs.getString(6),
                instant(rs, 7), instant(rs, 8), instant(rs, 9), uuids(rs.getArray(10)));
    }

    private static List<UUID> uuids(Array array) throws SQLException {
        return Arrays.stream((Object[]) array.getArray()).map(UUID.class::cast).toList();
    }

    static Map<String, Object> view(Row r) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("api_client_id", r.id().toString());
        m.put("name", r.name());
        m.put("key_prefix", r.prefix());
        m.put("scopes", r.scopes().stream().sorted().toList());
        m.put("quota_per_minute", r.quota());
        m.put("status", r.status());
        m.put("last_used_at", r.lastUsedAt() == null ? null : r.lastUsedAt().toString());
        m.put("space_ids", r.spaceIds().stream().map(UUID::toString).toList());
        m.put("created_at", r.createdAt().toString());
        m.put("revoked_at", r.revokedAt() == null ? null : r.revokedAt().toString());
        return m;
    }

    private static Instant instant(ResultSet rs, int col) throws SQLException {
        Timestamp t = rs.getTimestamp(col);
        return t == null ? null : t.toInstant();
    }

    private static Set<String> strings(Array array) throws SQLException {
        return array == null ? Set.of() : new LinkedHashSet<>(Arrays.asList((String[]) array.getArray()));
    }
}
