package pe.edu.pucp.tesis.spazia.space;

import java.time.ZoneId;

/** Datos del espacio que otros módulos leen sin tocar su tabla (modules.md §2): capacidad, umbrales de ocupación, zona y horario. */
public record SpaceProfile(int capacity, double occupancyLow, double occupancyHigh, double occupancyHysteresis, ZoneId timezone,
                           OpeningHours openingHours) {
}
