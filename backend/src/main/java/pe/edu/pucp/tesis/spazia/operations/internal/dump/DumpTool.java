package pe.edu.pucp.tesis.spazia.operations.internal.dump;

import java.io.IOException;
import java.nio.file.Path;

/** Genera el respaldo lógico en un archivo temporal (ADR-0017); el manejador lo sube y lo borra. */
interface DumpTool {

    /** Ejecuta el volcado en formato personalizado ({@code pg_dump -Fc}) hacia {@code target}; lanza si el proceso falla. */
    void dump(Path target) throws IOException, InterruptedException;
}
