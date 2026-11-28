package pe.edu.pucp.tesis.spazia.operations.internal.dump;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Invoca {@code pg_dump -Fc} contra la base de la aplicación (SPEC-024 R16). La contraseña viaja por {@code PGPASSWORD} en el entorno del
 * proceso, nunca en la línea de comandos ni en los registros; la salida del proceso se descarta.
 */
@Component
class PgDumpTool implements DumpTool {

    private final String url;
    private final String user;
    private final String password;
    private final String binary;

    PgDumpTool(@Value("${spring.datasource.url}") String url, @Value("${spring.datasource.username}") String user,
               @Value("${spring.datasource.password:}") String password,
               @Value("${spazia.operations.dump.pg-dump:pg_dump}") String binary) {
        this.url = url;
        this.user = user;
        this.password = password;
        this.binary = binary;
    }

    /** Orden de volcado. Los datos de cron se excluyen: tienen RLS y no se pueden leer (su definición sí va). */
    List<String> command(String target) {
        URI uri = uri();
        int port = uri.getPort() < 0 ? 5432 : uri.getPort();
        return List.of(binary, "-Fc", "--no-password", "--exclude-table-data=cron.*", "-h", uri.getHost(), "-p", Integer.toString(port),
                "-U", user, "-d", uri.getPath().substring(1), "-f", target);
    }

    /** Entorno del proceso: la contraseña y las mismas exigencias de TLS que la conexión de la aplicación. */
    Map<String, String> environment() {
        Map<String, String> environment = new LinkedHashMap<>();
        if (!password.isEmpty()) {
            environment.put("PGPASSWORD", password);
        }
        String query = uri().getQuery();
        for (String pair : query == null ? new String[0] : query.split("&")) {
            String[] parts = pair.split("=", 2);
            if (parts.length == 2 && parts[0].equals("sslmode")) {
                environment.put("PGSSLMODE", parts[1]);
            } else if (parts.length == 2 && parts[0].equals("sslrootcert")) {
                environment.put("PGSSLROOTCERT", parts[1]);
            }
        }
        return environment;
    }

    private URI uri() {
        return URI.create(url.replaceFirst("^jdbc:", ""));
    }

    @Override
    public void dump(Path target) throws IOException, InterruptedException {
        ProcessBuilder builder = new ProcessBuilder(command(target.toString())).redirectErrorStream(true);
        builder.redirectOutput(ProcessBuilder.Redirect.DISCARD);
        builder.environment().putAll(environment());
        Process process = builder.start();
        if (!process.waitFor(30, TimeUnit.MINUTES)) {
            process.destroyForcibly();
            throw new IOException("pg_dump superó el tiempo máximo de 30 minutos");
        }
        if (process.exitValue() != 0) {
            throw new IOException("pg_dump terminó con el código " + process.exitValue());
        }
    }
}
