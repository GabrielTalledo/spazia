package pe.edu.pucp.tesis.spazia.space;

import java.util.UUID;

/** Evento: el espacio pasó a {@code archived} (modules.md §3); identidad y reservas cierran lo que dependa de él. */
public record SpaceArchived(UUID spaceId) {
}
