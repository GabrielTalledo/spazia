-- Módulo alerting · F3 (LOTE-F3-03, SPEC-015 R1 y R7, 06 §9): índice para los indicadores y la exportación de alertas por espacio,
-- que filtran por space_id y opened_at en [from, to) incluidas las cerradas. ix_alert_active es parcial (solo abiertas).
CREATE INDEX IF NOT EXISTS ix_alert_space_opened ON alert (space_id, opened_at);
