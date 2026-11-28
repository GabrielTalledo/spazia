package pe.edu.pucp.tesis.spazia.operations.internal.dump;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Path;
import java.util.List;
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

    @Override
    public void dump(Path target) throws IOException, InterruptedException {
        URI uri = URI.create(url.replaceFirst("^jdbc:", ""));
        int port = uri.getPort() < 0 ? 5432 : uri.getPort();
        List<String> command = List.of(binary, "-Fc", "-h", uri.getHost(), "-p", Integer.toString(port), "-U", user,
                "-d", uri.getPath().substring(1), "-f", target.toString());
        ProcessBuilder builder = new ProcessBuilder(command).redirectErrorStream(true);
        builder.redirectOutput(ProcessBuilder.Redirect.DISCARD);
        if (!password.isEmpty()) {
            builder.environment().put("PGPASSWORD", password);
        }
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
