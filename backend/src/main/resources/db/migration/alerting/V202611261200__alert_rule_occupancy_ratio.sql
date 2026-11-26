-- Módulo alerting · LOTE-F2-05: condición combinada con ocupación (DLT-007) e índice de las reglas activas por espacio.
-- Aditiva: occupancy_ratio nulo deja la regla como puramente ambiental.

ALTER TABLE alert_rule ADD COLUMN occupancy_ratio real;
ALTER TABLE alert_rule ADD CONSTRAINT ck_alert_rule_occupancy CHECK (occupancy_ratio IS NULL OR (occupancy_ratio > 0 AND occupancy_ratio <= 1));

-- La evaluación periódica recorre las reglas habilitadas de cada espacio (una consulta por espacio y tick).
CREATE INDEX ix_alert_rule_enabled ON alert_rule (space_id) WHERE enabled;
