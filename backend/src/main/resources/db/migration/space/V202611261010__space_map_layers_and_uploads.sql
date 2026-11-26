-- Módulo space · F2 (SPEC-002 adenda 1.5.0): rangos propios de las capas de calor (SD-02) y subida directa de fotos
-- en dos pasos (03 D-22, ADR-0013). Migración aditiva.

-- Rangos propios por capa; sin fila, la capa usa los de referencia (OMS, NWS, 0,4 y 0,8 de la capacidad), que el servidor
-- calcula y no guarda. Solo colorea el mapa: el nivel de ocupación con histéresis sigue en space (RF-14).
CREATE TABLE space_map_layer (
    space_id uuid NOT NULL,
    layer text NOT NULL,
    bands jsonb NOT NULL,
    version integer NOT NULL,
    updated_by uuid NOT NULL,
    updated_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT pk_space_map_layer PRIMARY KEY (space_id, layer),
    CONSTRAINT fk_space_map_layer_space FOREIGN KEY (space_id) REFERENCES space (space_id),
    CONSTRAINT ck_space_map_layer_layer CHECK (layer IN ('occupancy', 'temperature', 'humidity', 'uv')),
    CONSTRAINT ck_space_map_layer_bands CHECK (jsonb_typeof(bands) = 'array' AND jsonb_array_length(bands) BETWEEN 2 AND 6),
    CONSTRAINT ck_space_map_layer_version CHECK (version >= 1)
);

-- Foto en espera de subida: sin dimensiones hasta procesarla; vence si no se confirma.
ALTER TABLE space_photo DROP CONSTRAINT ck_space_photo_status;
ALTER TABLE space_photo ADD CONSTRAINT ck_space_photo_status CHECK (status IN ('pending', 'processing', 'ready', 'failed'));
ALTER TABLE space_photo ALTER COLUMN width DROP NOT NULL;
ALTER TABLE space_photo ALTER COLUMN height DROP NOT NULL;
ALTER TABLE space_photo ADD COLUMN upload_expires_at timestamptz;
ALTER TABLE space_photo DROP CONSTRAINT ck_space_photo_size;
ALTER TABLE space_photo ADD CONSTRAINT ck_space_photo_size CHECK (
    size_bytes > 0 AND size_bytes <= 10485760
    AND (width IS NULL OR width > 0) AND (height IS NULL OR height > 0));
ALTER TABLE space_photo ADD CONSTRAINT ck_space_photo_ready CHECK (
    status <> 'ready' OR (width IS NOT NULL AND height IS NOT NULL AND thumb_key IS NOT NULL AND medium_key IS NOT NULL));
ALTER TABLE space_photo ADD CONSTRAINT ck_space_photo_pending CHECK (status <> 'pending' OR upload_expires_at IS NOT NULL);
CREATE INDEX ix_space_photo_pending ON space_photo (upload_expires_at) WHERE status = 'pending';
