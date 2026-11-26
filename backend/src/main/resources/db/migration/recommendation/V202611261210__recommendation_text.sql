-- Módulo recommendation · F2 (FE-72, RF-14): texto editable de cada recomendación por espacio, versionado por cambio.
-- Sin fila se usa el texto por defecto del sistema. Consulta: lectura por (space_id, recommendation_code), cubierta por la clave primaria.
CREATE TABLE recommendation_text (
    space_id uuid NOT NULL,
    recommendation_code text NOT NULL,
    text text NOT NULL,
    version integer NOT NULL DEFAULT 1,
    updated_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT pk_recommendation_text PRIMARY KEY (space_id, recommendation_code),
    CONSTRAINT ck_recommendation_text_code CHECK (recommendation_code ~ '^[a-z][a-z0-9_]{0,39}$'),
    CONSTRAINT ck_recommendation_text_len CHECK (char_length(text) BETWEEN 1 AND 280),
    CONSTRAINT ck_recommendation_text_version CHECK (version >= 1)
);
