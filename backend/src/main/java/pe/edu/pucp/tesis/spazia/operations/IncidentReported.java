package pe.edu.pucp.tesis.spazia.operations;

import java.util.UUID;

/** Una persona reportó una incidencia (FE-20, SPEC-029 R7); {@code notification} avisa a los operadores del espacio. */
public record IncidentReported(UUID incidentId, UUID spaceId, String category) {
}
