package pe.edu.pucp.tesis.spazia.space;

import java.time.Instant;
import java.util.List;

/**
 * Pronóstico del tiempo de un espacio (CAMBIO-019). Con el pronóstico desactivado, sin posición o con la fuente caída,
 * {@code available} es falso y no hay horas: nunca se muestra un dato inventado. {@code enclosure} es el cerramiento registrado
 * ({@code open}, {@code semi_open}, {@code closed}) o nulo.
 */
public record SpaceWeather(boolean enabled, boolean available, String enclosure, boolean showRain, boolean showTemperature,
                           boolean showWind, String temperatureUnit, String windUnit, RainAlert rainAlert, List<Hour> hours,
                           Double uvIndex, Instant fetchedAt, String attribution) {

    /** Primera hora futura con probabilidad de lluvia igual o mayor que el umbral del espacio. */
    public record RainAlert(Instant at, int probabilityPercent) {
    }

    public record Hour(Instant at, Double temperature, Integer rainProbabilityPercent, Double windSpeed, Integer weatherCode) {
    }

    public boolean closedEnclosure() {
        return "closed".equals(enclosure);
    }
}
