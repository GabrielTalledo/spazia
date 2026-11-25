-- Módulo occupancy · RF-14, SPEC-006 R23: nivel de ocupación con histéresis guardado en cada conteo (aditiva, ADR-0002).
-- Nulo si el conteo es nulo (INV-03) y en las filas anteriores a esta migración; solo la ingesta lo escribe.

ALTER TABLE occupancy_count ADD COLUMN level text;

ALTER TABLE occupancy_count
    ADD CONSTRAINT ck_occupancy_count_level CHECK (level IS NULL OR (count IS NOT NULL AND level IN ('low', 'medium', 'high')));
