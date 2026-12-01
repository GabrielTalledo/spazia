package pe.edu.pucp.tesis.spazia.integration.internal;

import java.sql.Array;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Persistencia de webhooks y de su bandeja de salida (SPEC-022 R10, R12, R13, R16; data-model §3.11): toda fila lleva
 * {@code space_id}, la entrega es única por (webhook, evento) salvo los reenvíos y el secreto solo se guarda cifrado.
 */
@Component
class WebhookStore {

    record Hook(UUID id, UUID spaceId, String url, List<String> eventTypes, String status, String description, int failures,
                Instant createdAt, Instant lastDeliveryAt, byte[] secret) {
    }

    record Delivery(UUID id, UUID spaceId, UUID webhookId, UUID eventId, String eventType, String payload, String state,
                    int attempts, Integer lastStatus, Instant deliveredAt, Instant nextAttemptAt, String lastError,
                    Instant createdAt, UUID redeliveryOf, Integer lastDurationMs) {
    }

    private static final String HOOK = """
            SELECT webhook_id, space_id, url, event_types, status, description, consecutive_failures, created_at,
                   last_delivery_at, secret_ciphertext FROM webhook""";
    /** Duración del último intento, por la clave primaria de {@code webhook_delivery_attempt}. */
    private static final String LAST_DURATION = """
            (SELECT a.duration_ms FROM webhook_delivery_attempt a WHERE a.space_id = webhook_delivery.space_id
                AND a.webhook_delivery_id = webhook_delivery.webhook_delivery_id ORDER BY a.attempt DESC LIMIT 1)""";
    private static final String DELIVERY = """
            SELECT webhook_delivery_id, space_id, webhook_id, event_id, event_type, payload::text, state, attempts, last_status,
                   delivered_at, next_attempt_at, last_error, created_at, redelivery_of,
            """ + LAST_DURATION + " FROM webhook_delivery";

    private final JdbcClient jdbc;

    WebhookStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    List<Hook> list(UUID space) {
        return jdbc.sql(HOOK + " WHERE space_id = ? ORDER BY created_at, webhook_id").param(space).query(this::hook).list();
    }

    Optional<Hook> find(UUID space, UUID id) {
        return jdbc.sql(HOOK + " WHERE space_id = ? AND webhook_id = ?").param(space).param(id).query(this::hook).optional();
    }

    List<Hook> subscribed(UUID space, String eventType) {
        return jdbc.sql(HOOK + " WHERE space_id = ? AND status = 'active' AND ? = ANY(event_types)").param(space).param(eventType)
                .query(this::hook).list();
    }

    boolean urlTaken(UUID space, String url, UUID except) {
        return jdbc.sql("SELECT count(*) FROM webhook WHERE space_id = ? AND url = ? AND (?::uuid IS NULL OR webhook_id <> ?::uuid)")
                .param(space).param(url).param(except).param(except).query(Integer.class).single() > 0;
    }

    void insert(UUID id, UUID space, String url, List<String> types, String description, byte[] secret) {
        jdbc.sql("""
                        INSERT INTO webhook (webhook_id, space_id, url, secret_ciphertext, event_types, status, description)
                        VALUES (?, ?, ?, ?, ?::text[], 'active', ?)""")
                .param(id).param(space).param(url).param(secret).param(types.toArray(String[]::new)).param(description).update();
    }

    void update(UUID space, UUID id, String url, List<String> types, String status, String description, boolean resetFailures) {
        jdbc.sql("""
                        UPDATE webhook SET url = ?, event_types = ?::text[], status = ?, description = ?, updated_at = now(),
                            consecutive_failures = CASE WHEN ? THEN 0 ELSE consecutive_failures END
                        WHERE space_id = ? AND webhook_id = ?""")
                .param(url).param(types.toArray(String[]::new)).param(status).param(description).param(resetFailures)
                .param(space).param(id).update();
    }

    void rotate(UUID space, UUID id, byte[] secret) {
        jdbc.sql("""
                        UPDATE webhook SET secret_ciphertext = ?, secret_version = secret_version + 1, updated_at = now()
                        WHERE space_id = ? AND webhook_id = ?""").param(secret).param(space).param(id).update();
    }

    /**
     * Borra el webhook y su cola, salvo que esté activo con entregas en vuelo (devuelve false). La fila queda bloqueada mientras se
     * decide: nadie puede encolar ni cambiar su estado entre la comprobación y el borrado (SPEC-022 §2.1 A).
     */
    @Transactional
    boolean deleteUnlessInFlight(UUID space, UUID id) {
        Optional<String> status = jdbc.sql("SELECT status FROM webhook WHERE space_id = ? AND webhook_id = ? FOR UPDATE")
                .param(space).param(id).query(String.class).optional();
        if (status.filter("active"::equals).isPresent() && jdbc.sql("SELECT count(*) FROM webhook_delivery "
                        + "WHERE space_id = ? AND webhook_id = ? AND state IN ('pending', 'retrying')")
                .param(space).param(id).query(Integer.class).single() > 0) {
            return false;
        }
        jdbc.sql("DELETE FROM webhook_delivery WHERE space_id = ? AND webhook_id = ?").param(space).param(id).update();
        jdbc.sql("DELETE FROM webhook WHERE space_id = ? AND webhook_id = ?").param(space).param(id).update();
        return true;
    }

    /** Encola una entrega; devuelve vacío si el evento ya estaba encolado para ese webhook (idempotencia por {@code event_id}). */
    Optional<UUID> enqueue(UUID space, UUID webhook, UUID eventId, String type, String payload, UUID redeliveryOf, Instant now) {
        UUID id = UUID.randomUUID();
        int n = jdbc.sql("""
                        INSERT INTO webhook_delivery (webhook_delivery_id, space_id, webhook_id, event_id, event_type, payload, state,
                            attempts, next_attempt_at, redelivery_of)
                        VALUES (?, ?, ?, ?, ?, ?::jsonb, 'pending', 0, ?, ?)
                        ON CONFLICT (webhook_id, event_id) WHERE redelivery_of IS NULL DO NOTHING""")
                .param(id).param(space).param(webhook).param(eventId).param(type).param(payload).param(Timestamp.from(now))
                .param(redeliveryOf).update();
        return n == 0 ? Optional.empty() : Optional.of(id);
    }

    Optional<Delivery> delivery(UUID space, UUID webhook, UUID id) {
        return jdbc.sql(DELIVERY + " WHERE space_id = ? AND webhook_id = ? AND webhook_delivery_id = ?").param(space)
                .param(webhook).param(id).query(this::delivery).optional();
    }

    /** Página de entregas, de la más reciente a la más antigua, después del cursor (created_at, id). */
    List<Delivery> deliveries(UUID space, UUID webhook, Instant beforeTs, UUID beforeId, int limit) {
        return jdbc.sql(DELIVERY + """
                         WHERE space_id = ? AND webhook_id = ?
                          AND (?::timestamptz IS NULL OR (created_at, webhook_delivery_id) < (?::timestamptz, ?::uuid))
                        ORDER BY created_at DESC, webhook_delivery_id DESC LIMIT ?""")
                .param(space).param(webhook).param(ts(beforeTs)).param(ts(beforeTs)).param(beforeId).param(limit)
                .query(this::delivery).list();
    }

    /**
     * Toma la entrega vencida más antigua de un webhook activo y la aparta {@code leaseSeconds} para que otra réplica no la envíe a la
     * vez (SKIP LOCKED). Las de webhooks en pausa o deshabilitados quedan quietas hasta que se reactiven.
     */
    Optional<Delivery> lease(Instant now, long leaseSeconds) {
        return jdbc.sql("""
                        UPDATE webhook_delivery SET next_attempt_at = ?::timestamptz + make_interval(secs => ?)
                        WHERE webhook_delivery_id = (
                            SELECT d.webhook_delivery_id FROM webhook_delivery d
                            WHERE d.state IN ('pending', 'retrying') AND d.next_attempt_at <= ?
                              AND EXISTS (SELECT 1 FROM webhook w WHERE w.space_id = d.space_id AND w.webhook_id = d.webhook_id
                                  AND w.status = 'active')
                            ORDER BY d.next_attempt_at LIMIT 1 FOR UPDATE SKIP LOCKED)
                        RETURNING webhook_delivery_id, space_id, webhook_id, event_id, event_type, payload::text, state, attempts,
                            last_status, delivered_at, next_attempt_at, last_error, created_at, redelivery_of,
                        """ + LAST_DURATION)
                .param(Timestamp.from(now)).param((double) leaseSeconds).param(Timestamp.from(now))
                .query(this::delivery).optional();
    }

    /** Registra el intento y fija el nuevo estado de la entrega en una sola transacción del llamador. */
    void recordAttempt(Delivery d, int attempt, Instant at, Integer status, String error, long ms, String state, Instant next) {
        jdbc.sql("""
                        INSERT INTO webhook_delivery_attempt (space_id, webhook_delivery_id, attempt, attempted_at, status_code, error, duration_ms)
                        VALUES (?, ?, ?, ?, ?, ?, ?)""")
                .param(d.spaceId()).param(d.id()).param(attempt).param(Timestamp.from(at)).param(status).param(error).param(ms).update();
        jdbc.sql("""
                        UPDATE webhook_delivery SET attempts = ?, state = ?, last_status = ?, last_error = ?, last_attempt_at = ?,
                            next_attempt_at = ?, delivered_at = CASE WHEN ? = 'delivered' THEN ?::timestamptz END
                        WHERE space_id = ? AND webhook_delivery_id = ?""")
                .param(attempt).param(state).param(status).param(error).param(Timestamp.from(at)).param(Timestamp.from(next))
                .param(state).param(Timestamp.from(at)).param(d.spaceId()).param(d.id()).update();
    }

    void markSuccess(UUID space, UUID webhook, Instant at) {
        jdbc.sql("UPDATE webhook SET consecutive_failures = 0, last_delivery_at = ? WHERE space_id = ? AND webhook_id = ?")
                .param(Timestamp.from(at)).param(space).param(webhook).update();
    }

    /** Suma una entrega muerta; si alcanza el umbral y estaba activo, lo deshabilita y devuelve el total. */
    Optional<Integer> markDead(UUID space, UUID webhook, int disableAfter) {
        int failures = jdbc.sql("""
                        UPDATE webhook SET consecutive_failures = consecutive_failures + 1, updated_at = now()
                        WHERE space_id = ? AND webhook_id = ? RETURNING consecutive_failures""")
                .param(space).param(webhook).query(Integer.class).single();
        if (failures < disableAfter) {
            return Optional.empty();
        }
        int changed = jdbc.sql("UPDATE webhook SET status = 'disabled' WHERE space_id = ? AND webhook_id = ? AND status <> 'disabled'")
                .param(space).param(webhook).update();
        return changed > 0 ? Optional.of(failures) : Optional.empty();
    }

    static Map<String, Object> view(Hook h) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("webhook_id", h.id().toString());
        m.put("url", h.url());
        m.put("event_types", h.eventTypes());
        m.put("status", h.status());
        m.put("description", h.description());
        m.put("consecutive_failures", h.failures());
        m.put("created_at", h.createdAt().toString());
        m.put("last_delivery_at", str(h.lastDeliveryAt()));
        return m;
    }

    static Map<String, Object> view(Delivery d) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("webhook_delivery_id", d.id().toString());
        m.put("event_id", d.eventId().toString());
        m.put("event_type", d.eventType());
        m.put("state", d.state());
        m.put("attempts", d.attempts());
        m.put("last_status", d.lastStatus());
        m.put("last_duration_ms", d.lastDurationMs());
        m.put("delivered_at", str(d.deliveredAt()));
        m.put("next_attempt_at", "pending".equals(d.state()) || "retrying".equals(d.state()) ? str(d.nextAttemptAt()) : null);
        m.put("last_error", d.lastError());
        m.put("created_at", d.createdAt().toString());
        m.put("redelivery_of", d.redeliveryOf() == null ? null : d.redeliveryOf().toString());
        return m;
    }

    private Hook hook(ResultSet rs, int i) throws SQLException {
        Array types = rs.getArray(4);
        return new Hook(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getString(3),
                Arrays.asList((String[]) types.getArray()), rs.getString(5), rs.getString(6), rs.getInt(7), instant(rs, 8),
                instant(rs, 9), rs.getBytes(10));
    }

    private Delivery delivery(ResultSet rs, int i) throws SQLException {
        return new Delivery(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getObject(3, UUID.class),
                rs.getObject(4, UUID.class), rs.getString(5), rs.getString(6), rs.getString(7), rs.getInt(8),
                (Integer) rs.getObject(9), instant(rs, 10), instant(rs, 11), rs.getString(12), instant(rs, 13),
                rs.getObject(14, UUID.class), (Integer) rs.getObject(15));
    }

    private static Instant instant(ResultSet rs, int col) throws SQLException {
        Timestamp t = rs.getTimestamp(col);
        return t == null ? null : t.toInstant();
    }

    private static Timestamp ts(Instant i) {
        return i == null ? null : Timestamp.from(i);
    }

    private static String str(Instant i) {
        return i == null ? null : i.toString();
    }
}
