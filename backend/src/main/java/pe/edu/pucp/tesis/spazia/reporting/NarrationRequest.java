package pe.edu.pucp.tesis.spazia.reporting;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** Petición de narración (SPEC-020 §2.2); {@code requestedBy} es nulo en tareas y {@code facts} son hechos deterministas. */
public record NarrationRequest(NarrationKind kind, UUID spaceId, UUID requestedBy, String contentHash, List<Fact> facts,
                               LocalDate periodFrom, LocalDate periodTo, boolean force) {

    public enum NarrationKind { REPORT_SUMMARY, DAILY_OPS }
}
