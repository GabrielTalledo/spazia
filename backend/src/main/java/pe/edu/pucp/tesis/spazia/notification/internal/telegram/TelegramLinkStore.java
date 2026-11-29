package pe.edu.pucp.tesis.spazia.notification.internal.telegram;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Vínculos, códigos de un uso (solo su SHA-256) y cursor del sondeo (FE-37, SPEC-026 §2.3). */
@Component
class TelegramLinkStore {

    private final JdbcClient jdbc;

    TelegramLinkStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    Optional<Long> chatOf(UUID user) {
        return jdbc.sql("SELECT chat_id FROM telegram_link WHERE app_user_id = ?").param(user).query(Long.class).optional();
    }

    Optional<Instant> linkedAt(UUID user) {
        return jdbc.sql("SELECT linked_at FROM telegram_link WHERE app_user_id = ?").param(user)
                .query((rs, n) -> rs.getObject(1, OffsetDateTime.class).toInstant()).optional();
    }

    /** Operadores activos, asignados al espacio y con vínculo (R15, INV-05). */
    List<UUID> linkedOperators(UUID space) {
        return jdbc.sql("""
                SELECT l.app_user_id FROM space_assignment sa
                  JOIN app_user u ON u.app_user_id = sa.app_user_id AND u.role = 'operator' AND u.status = 'active'
                  JOIN telegram_link l ON l.app_user_id = sa.app_user_id
                 WHERE sa.space_id = ?
                """).param(space).query(UUID.class).list();
    }

    boolean activeOperator(UUID user) {
        return jdbc.sql("SELECT count(*) FROM app_user WHERE app_user_id = ? AND role = 'operator' AND status = 'active'").param(user)
                .query(Long.class).single() > 0;
    }

    /** Vincula el chat; un chat pertenece a una sola cuenta y una cuenta a un solo chat. */
    void link(UUID user, long chat, Instant now) {
        jdbc.sql("DELETE FROM telegram_link WHERE chat_id = ? AND app_user_id <> ?").params(chat, user).update();
        jdbc.sql("INSERT INTO telegram_link (app_user_id, chat_id, linked_at) VALUES (?, ?, ?) ON CONFLICT (app_user_id) "
                        + "DO UPDATE SET chat_id = EXCLUDED.chat_id, linked_at = EXCLUDED.linked_at")
                .params(user, chat, utc(now)).update();
    }

    boolean unlink(UUID user) {
        return jdbc.sql("DELETE FROM telegram_link WHERE app_user_id = ?").param(user).update() == 1;
    }

    long codesSince(UUID user, Instant since) {
        return jdbc.sql("SELECT count(*) FROM telegram_link_code WHERE app_user_id = ? AND created_at > ?").params(user, utc(since))
                .query(Long.class).single();
    }

    /** Anula el código abierto anterior y guarda el nuevo; debe correr dentro de una transacción. */
    void replaceCode(UUID user, byte[] hash, Instant now, Instant expires) {
        jdbc.sql("UPDATE telegram_link_code SET consumed_at = ? WHERE app_user_id = ? AND consumed_at IS NULL")
                .params(utc(now), user).update();
        jdbc.sql("INSERT INTO telegram_link_code (code_hash, app_user_id, created_at, expires_at) VALUES (?, ?, ?, ?)")
                .params(hash, user, utc(now), utc(expires)).update();
    }

    /** Consume un código vigente y sin usar; devuelve a quién pertenece. */
    Optional<UUID> consume(byte[] hash, Instant now) {
        return jdbc.sql("UPDATE telegram_link_code SET consumed_at = :now WHERE code_hash = :hash AND consumed_at IS NULL "
                        + "AND expires_at > :now RETURNING app_user_id")
                .param("now", utc(now)).param("hash", hash).query(UUID.class).optional();
    }

    /** Las cuentas suprimidas (ARCO) pierden vínculo y códigos. */
    void dropErased() {
        for (String table : List.of("telegram_link", "telegram_link_code")) {
            jdbc.sql("DELETE FROM " + table + " t USING app_user u WHERE u.app_user_id = t.app_user_id AND u.status = 'anonymized'")
                    .update();
        }
    }

    long nextOffset() {
        return jdbc.sql("SELECT last_update_id + 1 FROM telegram_poll_state WHERE id = 1").query(Long.class).optional().orElse(0L);
    }

    void saveOffset(long updateId, Instant now) {
        jdbc.sql("INSERT INTO telegram_poll_state (id, last_update_id, polled_at) VALUES (1, ?, ?) ON CONFLICT (id) DO UPDATE "
                        + "SET last_update_id = EXCLUDED.last_update_id, polled_at = EXCLUDED.polled_at")
                .params(updateId, utc(now)).update();
    }

    private static OffsetDateTime utc(Instant i) {
        return i.atOffset(ZoneOffset.UTC);
    }
}
