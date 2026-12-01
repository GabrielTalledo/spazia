package pe.edu.pucp.tesis.spazia.space;

import java.util.UUID;

/** Pronóstico opcional por espacio para otros módulos (CAMBIO-019): recomendaciones y asistente. La autorización la aplica quien llama. */
public interface SpaceWeatherQuery {

    /** Nunca falla por la fuente externa: si no hay pronóstico responde con {@code available = false}. */
    SpaceWeather weather(UUID spaceId);
}
