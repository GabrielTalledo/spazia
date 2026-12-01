-- Módulo alerting · CAMBIO-019: procedimiento de respuesta por regla (racionalización de alarmas: consecuencia y
-- acción, ANSI/ISA-18.2 e IEC 62682). Ambos campos son opcionales. Migración aditiva.
ALTER TABLE alert_rule ADD COLUMN response_steps text;
ALTER TABLE alert_rule ADD COLUMN consequence text;
ALTER TABLE alert_rule ADD CONSTRAINT ck_alert_rule_response_steps
    CHECK (response_steps IS NULL OR char_length(response_steps) BETWEEN 1 AND 600);
ALTER TABLE alert_rule ADD CONSTRAINT ck_alert_rule_consequence
    CHECK (consequence IS NULL OR char_length(consequence) BETWEEN 1 AND 200);
