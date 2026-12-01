-- Módulo reporting · CAMBIO-022: umbrales del análisis por espacio. Solo se guarda lo que se aparta de la referencia: sin
-- fila el criterio usa la referencia. Con origen alert_rule el valor se toma de la regla al leer. No modifica las alertas.
CREATE TABLE analysis_threshold (
    space_id uuid NOT NULL,
    criterion text NOT NULL,
    source text NOT NULL,
    value numeric(8, 3),
    updated_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT pk_analysis_threshold PRIMARY KEY (space_id, criterion),
    CONSTRAINT fk_analysis_threshold_space FOREIGN KEY (space_id) REFERENCES space (space_id),
    CONSTRAINT ck_analysis_threshold_criterion CHECK (criterion IN
        ('uv', 'temperature', 'heat_index', 'humidity', 'jump_temperature', 'jump_humidity', 'jump_uv')),
    CONSTRAINT ck_analysis_threshold_source CHECK (source IN ('alert_rule', 'custom')),
    CONSTRAINT ck_analysis_threshold_value CHECK ((source = 'custom') = (value IS NOT NULL))
);
