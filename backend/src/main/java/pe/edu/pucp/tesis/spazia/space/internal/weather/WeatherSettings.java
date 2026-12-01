package pe.edu.pucp.tesis.spazia.space.internal.weather;

/** Configuración del pronóstico de un espacio (tabla {@code space_weather_setting}); sin fila, desactivado (CAMBIO-019). */
record WeatherSettings(String enclosure, boolean enabled, boolean showRain, boolean showTemperature, boolean showWind,
                       int rainThresholdPercent, String temperatureUnit, String windUnit, Double latitude, Double longitude) {

    static final WeatherSettings NONE = new WeatherSettings(null, false, true, true, false, 60, "celsius", "kmh", null, null);

    /** Activo por omisión en espacios abiertos y semicerrados; desactivado en cerrados o sin dato de cerramiento. */
    static boolean enabledByDefault(String enclosure) {
        return "open".equals(enclosure) || "semi_open".equals(enclosure);
    }
}
