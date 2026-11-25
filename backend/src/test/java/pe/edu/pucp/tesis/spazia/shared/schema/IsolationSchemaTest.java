package pe.edu.pucp.tesis.spazia.shared.schema;

import static org.assertj.core.api.Assertions.assertThat;
import static pe.edu.pucp.tesis.spazia.shared.schema.Fx.count;
import static pe.edu.pucp.tesis.spazia.shared.schema.Fx.exec;

import java.sql.Connection;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import pe.edu.pucp.tesis.support.TestDatabase;
import pe.edu.pucp.tesis.support.TestDatabase.IsolatedDatabase;

/** SPEC-006 R42 (X-21): cada clase de prueba usa su propia base clonada de la plantilla migrada; sin filas compartidas. */
class IsolationSchemaTest {

    @Test
    @DisplayName("SPEC-006 R42: dos clases que insertan la misma fila en paralelo pasan y ninguna ve las filas de la otra")
    void r42ParallelClassesDoNotShareRows() throws Exception {
        UUID sameId = UUID.randomUUID();
        CountDownLatch bothInserted = new CountDownLatch(2);
        List<CompletableFuture<Long>> classes = List.of(runAsClass(sameId, bothInserted), runAsClass(sameId, bothInserted));
        for (CompletableFuture<Long> f : classes) {
            assertThat(f.get()).as("filas de espacio visibles para la clase").isEqualTo(1);
        }
    }

    @Test
    @DisplayName("SPEC-006 R42: la plantilla migrada queda sin filas de las clases")
    void r42TemplateStaysClean() throws Exception {
        IsolatedDatabase db = TestDatabase.isolated();
        try (Connection c = db.owner()) {
            Fx.space(c);
        }
        try (Connection admin = TestDatabase.admin("spazia_template")) {
            assertThat(count(admin, "SELECT count(*) FROM space")).isZero();
        }
    }

    private static CompletableFuture<Long> runAsClass(UUID sameId, CountDownLatch bothInserted) {
        return CompletableFuture.supplyAsync(() -> {
            try (Connection c = TestDatabase.isolated().owner()) {
                exec(c, "INSERT INTO space (space_id, name, slug, kind, capacity, opening_hours, color, public_data_enabled, status) "
                        + "VALUES (?, 'Cancha', 'abcdefghij', 'court', 20, '{}'::jsonb, '#112233', false, 'active')", sameId);
                bothInserted.countDown();
                bothInserted.await();
                return count(c, "SELECT count(*) FROM space");
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        });
    }
}
