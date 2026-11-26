package pe.edu.pucp.tesis.spazia.shared;

import java.time.Instant;

/** Ocupación vigente de un espacio: suma de las últimas capturas de sus zonas y el nivel más alto entre ellas (nulos = sin dato). {@code quality} es la peor calidad entre sus últimas capturas. */
public record OccupancySnapshot(Integer count, Integer countLow, Integer countHigh, String level, Instant ts, String quality) {
}
