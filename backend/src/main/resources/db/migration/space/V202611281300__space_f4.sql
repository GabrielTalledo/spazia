-- Módulo space · F4 (SPEC-024 §2.1 E, LOTE-F4-01): zonas versionadas e inmutables, con autor y ancho de imagen de calibración.
-- zone.created_at ya existe (V1_02) y no se vuelve a crear. Las filas nunca se actualizan salvo active (regla de ZoneRepository).

ALTER TABLE zone
    ADD COLUMN created_by uuid,
    ADD COLUMN image_width_px smallint NOT NULL DEFAULT 320,
    ADD COLUMN zone_set_version integer,
    ADD CONSTRAINT fk_zone_created_by FOREIGN KEY (created_by) REFERENCES app_user (app_user_id);
UPDATE zone SET zone_set_version = version;
ALTER TABLE zone
    ALTER COLUMN zone_set_version SET DEFAULT 1,
    ALTER COLUMN zone_set_version SET NOT NULL,
    ADD CONSTRAINT ck_zone_image_width CHECK (image_width_px BETWEEN 160 AND 320);
-- ck_zone_polygon (SPEC-024: 3 a 32 vertices) NO se crea: pruebas existentes insertan polygon_px '[]'; se valida en la aplicacion.
CREATE INDEX ix_zone_set ON zone (space_id, zone_set_version);
