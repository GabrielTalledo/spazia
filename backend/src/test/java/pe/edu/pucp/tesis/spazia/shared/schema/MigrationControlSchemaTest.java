package pe.edu.pucp.tesis.spazia.shared.schema;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.Comparator;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** SPEC-006 R44 y SPEC-001 R11 (d): el control de la CI rechaza migraciones que mutan audit_log o repiten V1_* por módulo. */
class MigrationControlSchemaTest {

    private static final Path MIGRATIONS = Path.of("src", "main", "resources", "db", "migration").toAbsolutePath();
    private static final Path CONTROL = Path.of("..", "scripts", "ci", "check_migrations.py").toAbsolutePath().normalize();

    @Test
    @DisplayName("SPEC-006 R44: el árbol real de migraciones pasa el control")
    void r44RealTreePasses() throws Exception {
        assertThat(control(MIGRATIONS)).isZero();
    }

    @Test
    @DisplayName("SPEC-001 R11 (d) y SPEC-006 R44: una migración con DELETE FROM audit_log hace fallar el control")
    void r11dDeleteFromAuditLogRejected(@TempDir Path tmp) throws Exception {
        Path copy = copyTree(tmp);
        Files.writeString(copy.resolve("audit").resolve("V1_15__audit_init.sql"), "\nDELETE FROM audit_log WHERE true;\n",
                StandardOpenOption.APPEND);
        assertThat(control(copy)).isNotZero();
    }

    @Test
    @DisplayName("SPEC-006 R44: dos V1_* en un módulo hacen fallar el control")
    void r44TwoV1InOneModuleRejected(@TempDir Path tmp) throws Exception {
        Path copy = copyTree(tmp);
        Files.writeString(copy.resolve("space").resolve("V1_16__space_init.sql"), "SELECT 1;\n", StandardOpenOption.CREATE);
        assertThat(control(copy)).isNotZero();
    }

    private static int control(Path root) throws IOException, InterruptedException {
        String python = System.getProperty("os.name").toLowerCase().contains("win") ? "python" : "python3";
        Process p = new ProcessBuilder(python, "-X", "utf8", CONTROL.toString(), root.toString()).redirectErrorStream(true).start();
        p.getInputStream().readAllBytes();
        return p.waitFor();
    }

    private static Path copyTree(Path tmp) throws IOException {
        Path target = tmp.resolve("migration");
        try (Stream<Path> files = Files.walk(MIGRATIONS)) {
            for (Path src : files.sorted(Comparator.naturalOrder()).toList()) {
                Path dest = target.resolve(MIGRATIONS.relativize(src).toString());
                if (Files.isDirectory(src)) {
                    Files.createDirectories(dest);
                } else {
                    Files.copy(src, dest, StandardCopyOption.REPLACE_EXISTING);
                }
            }
        }
        return target;
    }
}
