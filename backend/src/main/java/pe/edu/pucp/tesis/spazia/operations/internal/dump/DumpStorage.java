package pe.edu.pucp.tesis.spazia.operations.internal.dump;

import java.nio.file.Path;

/** Destino del respaldo lógico: el depósito de respaldos (ADR-0017), con los prefijos {@code daily/} y {@code weekly/}. */
interface DumpStorage {

    void put(String key, Path file);
}
