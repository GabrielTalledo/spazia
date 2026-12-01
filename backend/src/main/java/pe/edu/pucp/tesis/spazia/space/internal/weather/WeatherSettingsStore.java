package pe.edu.pucp.tesis.spazia.space.internal.weather;

import java.sql.Types;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.SqlParameterValue;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Lectura y escritura de la configuración del pronóstico, siempre por {@code space_id} (clave primaria). */
@Component
class WeatherSettingsStore {

    private final JdbcClient jdbc;

    WeatherSettingsStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    Optional<WeatherSettings> find(UUID spaceId) {
        return jdbc.sql("""
                        SELECT enclosure, enabled, show_rain, show_temperature, show_wind, rain_threshold_percent, temperature_unit,
                               wind_unit, latitude, longitude
                          FROM space_weather_setting WHERE space_id = ?""")
                .param(spaceId)
                .query((rs, i) -> new WeatherSettings(rs.getString(1), rs.getBoolean(2), rs.getBoolean(3), rs.getBoolean(4),
                        rs.getBoolean(5), rs.getInt(6), rs.getString(7), rs.getString(8), rs.getObject(9, Double.class),
                        rs.getObject(10, Double.class)))
                .optional();
    }

    void save(UUID spaceId, WeatherSettings s, UUID userId) {
        jdbc.sql("""
                        INSERT INTO space_weather_setting (space_id, enclosure, enabled, show_rain, show_temperature, show_wind,
                               rain_threshold_percent, temperature_unit, wind_unit, latitude, longitude, updated_by)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                        ON CONFLICT (space_id) DO UPDATE SET enclosure = EXCLUDED.enclosure, enabled = EXCLUDED.enabled,
                               show_rain = EXCLUDED.show_rain, show_temperature = EXCLUDED.show_temperature,
                               show_wind = EXCLUDED.show_wind, rain_threshold_percent = EXCLUDED.rain_threshold_percent,
                               temperature_unit = EXCLUDED.temperature_unit, wind_unit = EXCLUDED.wind_unit,
                               latitude = EXCLUDED.latitude, longitude = EXCLUDED.longitude, updated_by = EXCLUDED.updated_by,
                               updated_at = now()""")
                .param(spaceId).param(new SqlParameterValue(Types.VARCHAR, s.enclosure())).param(s.enabled()).param(s.showRain())
                .param(s.showTemperature()).param(s.showWind()).param(s.rainThresholdPercent()).param(s.temperatureUnit())
                .param(s.windUnit()).param(new SqlParameterValue(Types.DOUBLE, s.latitude()))
                .param(new SqlParameterValue(Types.DOUBLE, s.longitude())).param(userId).update();
    }
}
