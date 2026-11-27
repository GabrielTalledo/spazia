-- Módulo booking · F3 (LOTE-F3-03, SPEC-015 R5, 06 §9): índice para las estadísticas y la exportación de reservas por espacio,
-- que filtran por space_id y starts_at en [from, to). ix_reservation_user empieza por la persona y no sirve a esa consulta.
CREATE INDEX IF NOT EXISTS ix_reservation_space_start ON reservation (space_id, starts_at);
