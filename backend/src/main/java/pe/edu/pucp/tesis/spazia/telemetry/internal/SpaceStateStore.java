package pe.edu.pucp.tesis.spazia.telemetry.internal;

import static pe.edu.pucp.tesis.spazia.telemetry.internal.ReadingStore.utc;

import java.sql.Types;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Último valor por variable en {@code space_state}, monótono en {@code ts} (03 D-05 L573, X-04, INV-03): se actualiza en la
 * transacción de la ingesta solo si la fila del minuto fue creada o reemplazada; un duplicado nunca toca la fila.
 */
@Component
class SpaceStateStore {

    // Desempate determinista (X-04): con el mismo ts solo gana la fila corregida que sustituyó a una marcada (:replaced).
    // La banda sale del catálogo: la primera cuya cota superior alcanza el valor; sin valor no hay banda (INV-03).
    private static final String UPSERT = """
            INSERT INTO space_state (space_id, variable_id, value, category, ts, updated_at)
            VALUES (:space, :variable, :value, (
                SELECT b.band ->> 'name'
                FROM variable_catalog c, jsonb_array_elements(c.categories) WITH ORDINALITY AS b(band, pos)
                WHERE c.variable_id = :variable AND (b.band ->> 'max')::float8 >= :value
                ORDER BY b.pos LIMIT 1), :ts, :now)
            ON CONFLICT (space_id, variable_id) DO UPDATE SET value = excluded.value, category = excluded.category,
                ts = excluded.ts, updated_at = excluded.updated_at
            WHERE excluded.ts > space_state.ts OR (excluded.ts = space_state.ts AND :replaced)
            RETURNING updated_at
            """;

    private final JdbcClient jdbc;

    SpaceStateStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** @return el instante {@code updated_at} escrito si la fila cambió; vacío si el valor era más viejo o empataba sin ganar. */
    Optional<Instant> apply(UUID space, short variableId, ReadingStore.Minute minute, boolean replaced, Instant now) {
        return jdbc.sql(UPSERT)
                .param("space", space).param("variable", variableId)
                .param("value", minute.mean(), Types.REAL)
                .param("ts", utc(minute.ts())).param("now", utc(now)).param("replaced", replaced)
                .query((rs, i) -> rs.getObject(1, java.time.OffsetDateTime.class).toInstant())
                .optional();
    }
}
