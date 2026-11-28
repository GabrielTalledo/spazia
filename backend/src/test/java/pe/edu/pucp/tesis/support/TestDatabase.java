package pe.edu.pucp.tesis.support;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.concurrent.atomic.AtomicInteger;
import org.flywaydb.core.Flyway;
import org.testcontainers.containers.Container.ExecResult;
import org.testcontainers.images.builder.ImageFromDockerfile;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * PostgreSQL de pruebas con las mismas extensiones que la base real (pg_partman, pg_cron, btree_gist).
 * Una sola vez por ejecución: arranca el contenedor, aplica el bootstrap y las migraciones en la base plantilla
 * {@code spazia_template}; cada clase o contexto obtiene luego su propia base con {@code CREATE DATABASE ... TEMPLATE} (X-21, SPEC-006 R42).
 * pg_cron vive en la base {@code postgres}, de modo que la plantilla no tiene sesiones del planificador y puede clonarse;
 * allí las migraciones omiten el agendado de trabajos (ver el auxiliar spazia_schedule en V1_01).
 */
public final class TestDatabase {

    public static final String OWNER_USER = "spazia_owner";
    public static final String APP_USER = "spazia_app";
    // Contraseñas solo de pruebas, de un contenedor que se destruye al terminar.
    public static final String OWNER_PASSWORD = "owner-test-only";
    public static final String APP_PASSWORD = "app-test-only";

    private static final String TEMPLATE = "spazia_template";
    private static final String IMAGE_ENV = "SPAZIA_TEST_DB_IMAGE";
    private static final AtomicInteger SEQUENCE = new AtomicInteger();
    private static final PostgreSQLContainer CONTAINER;

    static {
        try {
            CONTAINER = new PostgreSQLContainer(resolveImage())
                    .withDatabaseName("postgres")
                    .withUsername("postgres")
                    .withPassword("admin-test-only")
                    // Cada contexto de Spring en caché retiene su pool y su escucha; el límite por omisión (100) no alcanza.
                    .withCommand("postgres", "-c", "shared_preload_libraries=pg_cron", "-c", "cron.database_name=postgres",
                            "-c", "max_connections=300");
            CONTAINER.start();
            prepareTemplate();
        } catch (Exception e) {
            throw new IllegalStateException("No se pudo preparar la base de pruebas", e);
        }
    }

    private TestDatabase() {
    }

    /** Una base nueva y vacía de datos, con el esquema completo, aislada de las demás. */
    public static IsolatedDatabase isolated() {
        String name = "spazia_t" + SEQUENCE.incrementAndGet() + "_" + Long.toHexString(System.nanoTime());
        try (Connection c = admin("postgres"); Statement s = c.createStatement()) {
            s.execute("CREATE DATABASE " + name + " TEMPLATE " + TEMPLATE + " OWNER " + OWNER_USER);
        } catch (SQLException e) {
            throw new IllegalStateException("No se pudo clonar la plantilla", e);
        }
        return new IsolatedDatabase(name);
    }

    /** Conexión administrativa (superusuario) a la base indicada. */
    public static Connection admin(String database) throws SQLException {
        return DriverManager.getConnection(url(database), CONTAINER.getUsername(), CONTAINER.getPassword());
    }

    /** Registro del motor (para comprobar que deja constancia de las sentencias rechazadas, SPEC-001 R11 b). */
    public static String engineLog() {
        return CONTAINER.getLogs();
    }

    public static String url(String database) {
        return "jdbc:postgresql://" + CONTAINER.getHost() + ":" + CONTAINER.getMappedPort(5432) + "/" + database;
    }

    private static DockerImageName resolveImage() throws Exception {
        String prebuilt = System.getenv(IMAGE_ENV);
        String tag = prebuilt != null && !prebuilt.isBlank()
                ? prebuilt
                : new ImageFromDockerfile("tesis-spazia-local-db:18", false)
                        .withDockerfile(Path.of("..", "infra", "local", "postgres", "Dockerfile").toAbsolutePath().normalize())
                        .get();
        return DockerImageName.parse(tag).asCompatibleSubstituteFor("postgres");
    }

    /**
     * Aplica el bootstrap y las migraciones en la base {@code postgres}, la única con pg_cron, para dejarla como la del
     * servidor (con el esquema {@code cron}). Es idempotente.
     */
    public static synchronized void migrateCronDatabase() throws SQLException, IOException {
        prepare("postgres");
    }

    /** Ejecuta una orden dentro del contenedor de la base (herramientas cliente de su misma versión). */
    public static ExecResult exec(String... command) throws IOException, InterruptedException {
        return CONTAINER.execInContainer(command);
    }

    private static void prepareTemplate() throws SQLException, IOException {
        try (Connection c = admin("postgres"); Statement s = c.createStatement()) {
            s.execute("CREATE DATABASE " + TEMPLATE);
        }
        prepare(TEMPLATE);
    }

    private static void prepare(String database) throws SQLException, IOException {
        String bootstrap = Files.readString(
                Path.of("src", "main", "resources", "db", "bootstrap", "bootstrap.sql"), StandardCharsets.UTF_8);
        try (Connection c = admin(database); Statement s = c.createStatement()) {
            s.execute(bootstrap);
        }
        try (Connection c = admin("postgres"); Statement s = c.createStatement()) {
            s.execute("ALTER ROLE " + OWNER_USER + " PASSWORD '" + OWNER_PASSWORD + "'");
            s.execute("ALTER ROLE " + APP_USER + " PASSWORD '" + APP_PASSWORD + "'");
        }
        Flyway.configure()
                .dataSource(url(database), OWNER_USER, OWNER_PASSWORD)
                .locations("classpath:db/migration")
                .load()
                .migrate();
    }

    /** Base clonada para una clase o contexto de pruebas. */
    public static final class IsolatedDatabase {
        private final String name;

        IsolatedDatabase(String name) {
            this.name = name;
        }

        public String name() {
            return name;
        }

        public String jdbcUrl() {
            return url(name);
        }

        public Connection owner() throws SQLException {
            return DriverManager.getConnection(jdbcUrl(), OWNER_USER, OWNER_PASSWORD);
        }

        public Connection app() throws SQLException {
            return DriverManager.getConnection(jdbcUrl(), APP_USER, APP_PASSWORD);
        }

        public Connection admin() throws SQLException {
            return TestDatabase.admin(name);
        }
    }
}
