package pe.edu.pucp.tesis.spazia.space.internal.weather;

import java.io.IOException;
import java.time.Instant;
import java.util.List;

/** Fuente externa del pronóstico por hora; sustituible en las pruebas. */
interface ForecastSource {

    /** Hora del pronóstico; cualquier valor puede faltar y nunca se rellena con cero. */
    record Point(Instant at, Double temperature, Integer rainProbability, Double windSpeed, Integer weatherCode, Double uvIndex) {
    }

    List<Point> hourly(double latitude, double longitude, String temperatureUnit, String windUnit) throws IOException;
}
