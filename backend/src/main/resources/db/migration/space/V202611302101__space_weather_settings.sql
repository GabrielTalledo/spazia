-- Módulo space · CAMBIO-019: pronóstico del tiempo opcional y configurable por espacio. Sin fila, el pronóstico está
-- desactivado. La posición sale del contorno del espacio; latitude y longitude solo se usan cuando no hay contorno.
CREATE TABLE space_weather_setting (
    space_id uuid NOT NULL,
    enclosure text,
    enabled boolean NOT NULL,
    show_rain boolean NOT NULL DEFAULT true,
    show_temperature boolean NOT NULL DEFAULT true,
    show_wind boolean NOT NULL DEFAULT false,
    rain_threshold_percent smallint NOT NULL DEFAULT 60,
    temperature_unit text NOT NULL DEFAULT 'celsius',
    wind_unit text NOT NULL DEFAULT 'kmh',
    latitude double precision,
    longitude double precision,
    updated_by uuid NOT NULL,
    updated_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT pk_space_weather_setting PRIMARY KEY (space_id),
    CONSTRAINT fk_space_weather_setting_space FOREIGN KEY (space_id) REFERENCES space (space_id),
    CONSTRAINT ck_space_weather_setting_enclosure CHECK (enclosure IS NULL OR enclosure IN ('open', 'semi_open', 'closed')),
    CONSTRAINT ck_space_weather_setting_threshold CHECK (rain_threshold_percent BETWEEN 10 AND 100),
    CONSTRAINT ck_space_weather_setting_temperature CHECK (temperature_unit IN ('celsius', 'fahrenheit')),
    CONSTRAINT ck_space_weather_setting_wind CHECK (wind_unit IN ('kmh', 'ms')),
    CONSTRAINT ck_space_weather_setting_position CHECK (
        (latitude IS NULL) = (longitude IS NULL)
        AND (latitude IS NULL OR (latitude BETWEEN -90 AND 90 AND longitude BETWEEN -180 AND 180)))
);
