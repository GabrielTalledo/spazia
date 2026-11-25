package pe.edu.pucp.tesis.spazia.shared.schema;

import static org.assertj.core.api.Assertions.assertThat;
import static pe.edu.pucp.tesis.spazia.shared.schema.Fx.count;
import static pe.edu.pucp.tesis.spazia.shared.schema.Fx.exec;
import static pe.edu.pucp.tesis.spazia.shared.schema.Fx.sqlState;

import java.sql.Connection;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import pe.edu.pucp.tesis.support.TestDatabase;
import pe.edu.pucp.tesis.support.TestDatabase.IsolatedDatabase;

/** SPEC-001 R7 y R8: las restricciones EXCLUDE de calendar_slot y de node_assignment (D-04, D-11). */
class ExclusionSchemaTest {

    private static final String EXCLUSION_VIOLATION = "23P01";
    /** Bajo contención, PostgreSQL resuelve algunos choques de EXCLUDE como interbloqueo; la API los traduce igual a 409. */
    private static final String DEADLOCK_DETECTED = "40P01";
    private static IsolatedDatabase db;
    private static Connection c;

    @BeforeAll
    static void open() throws Exception {
        db = TestDatabase.isolated();
        c = db.owner();
    }

    @AfterAll
    static void close() throws Exception {
        c.close();
    }

    @Test
    @DisplayName("SPEC-001 R7: 20 inserciones concurrentes de la misma franja dejan exactamente 1 activa (las demás 23P01 o 40P01 = 409)")
    void r7TwentyConcurrentSlots() throws Exception {
        UUID space = Fx.space(c);
        int n = 20;
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(n);
        List<Future<String>> results = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            results.add(pool.submit(() -> {
                try (Connection own = db.owner()) {
                    start.await();
                    return sqlState(() -> Fx.slot(own, space, "2030-06-01T10:00Z", "2030-06-01T11:00Z", "reservation"));
                }
            }));
        }
        start.countDown();
        int ok = 0;
        int rejected = 0;
        for (Future<String> f : results) {
            String state = f.get();
            if (state != null && !EXCLUSION_VIOLATION.equals(state) && !DEADLOCK_DETECTED.equals(state)) {
                throw new AssertionError("SQLSTATE inesperado en un hilo: " + state);
            }
            if (state == null) {
                ok++;
            } else {
                rejected++;
            }
        }
        pool.shutdown();
        assertThat(ok).isEqualTo(1);
        assertThat(rejected).as("hilos rechazados con 23P01 o 40P01 (aceptados: %s)", ok).isEqualTo(n - 1);
        assertThat(count(c, "SELECT count(*) FROM calendar_slot WHERE space_id = ? AND status = 'active'", space)).isEqualTo(1);
    }

    @Test
    @DisplayName("SPEC-001 R7: un cierre sobre una reserva activa se rechaza; sobre una cancelada o en otro espacio, no")
    void r7ClosureOverReservation() throws Exception {
        UUID space = Fx.space(c);
        UUID reserved = Fx.slot(c, space, "2030-07-01T10:00Z", "2030-07-01T11:00Z", "reservation");
        assertThat(sqlState(() -> Fx.slot(c, space, "2030-07-01T10:30Z", "2030-07-01T12:00Z", "closure"))).isEqualTo(EXCLUSION_VIOLATION);
        assertThat(sqlState(() -> Fx.slot(c, space, "2030-07-01T11:00Z", "2030-07-01T12:00Z", "closure"))).isNull();
        assertThat(sqlState(() -> Fx.slot(c, Fx.space(c), "2030-07-01T10:30Z", "2030-07-01T12:00Z", "closure"))).isNull();
        exec(c, "UPDATE calendar_slot SET status = 'cancelled' WHERE calendar_slot_id = ?", reserved);
        assertThat(sqlState(() -> Fx.slot(c, space, "2030-07-01T10:15Z", "2030-07-01T10:45Z", "closure"))).isNull();
    }

    @Test
    @DisplayName("SPEC-001 R8: ex_node_assignment_node impide un nodo en dos espacios con rango solapado")
    void r8NodeInTwoSpaces() throws Exception {
        UUID node = Fx.node(c);
        UUID a = Fx.space(c);
        UUID b = Fx.space(c);
        assign(node, a, "2030-01-01T00:00Z", null);
        assertThat(sqlState(() -> assign(node, b, "2030-02-01T00:00Z", null))).isEqualTo(EXCLUSION_VIOLATION);
        // Con el periodo anterior cerrado, el siguiente es válido.
        UUID node2 = Fx.node(c);
        assign(node2, a, "2029-01-01T00:00Z", "2029-06-01T00:00Z");
        assertThat(sqlState(() -> assign(node2, b, "2029-06-01T00:00Z", null))).isNull();
    }

    @Test
    @DisplayName("SPEC-001 R8: ex_node_assignment_space impide dos nodos en el mismo espacio con rango solapado")
    void r8SpaceWithTwoNodes() throws Exception {
        UUID space = Fx.space(c);
        assign(Fx.node(c), space, "2030-01-01T00:00Z", null);
        assertThat(sqlState(() -> assign(Fx.node(c), space, "2031-01-01T00:00Z", "2031-02-01T00:00Z"))).isEqualTo(EXCLUSION_VIOLATION);
    }

    private static void assign(UUID node, UUID space, String from, String to) throws java.sql.SQLException {
        exec(c, "INSERT INTO node_assignment (node_assignment_id, node_id, space_id, valid) "
                + "VALUES (gen_random_uuid(), ?, ?, tstzrange(?::timestamptz, ?::timestamptz))", node, space, from, to);
    }
}
