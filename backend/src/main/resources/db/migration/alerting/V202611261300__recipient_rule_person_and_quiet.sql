-- Módulo alerting · F3 (FE-108, RF-13, D-17, DLT-015; SPEC-002 adenda 1.6.0): destinatario por rol o por persona y silencio activable.
-- target_role sigue obligatorio. Con target_user_id la regla apunta a esa persona, que debe tener ese rol en el espacio; notification lo
-- comprueba al resolver destinatarios y omite la regla si ya no lo tiene. La regla de una persona se borra con su cuenta (ARCO, 03 §8).
-- El escalamiento ya existe en alert_rule.escalation_minutes (5 a 120, 30 por defecto, DLT-015) y las horas de silencio en
-- quiet_start y quiet_end (22:00 a 07:00, hora del espacio). El silencio aplica solo a severidad baja y media; la alta nunca se silencia.
ALTER TABLE recipient_rule
    ADD COLUMN target_user_id uuid,
    ADD COLUMN quiet_enabled boolean NOT NULL DEFAULT true,
    ADD CONSTRAINT fk_recipient_rule_user FOREIGN KEY (target_user_id) REFERENCES app_user (app_user_id) ON DELETE CASCADE;

-- Consulta: reglas de una persona (borrado de la cuenta y vista «mis reglas»).
CREATE INDEX ix_recipient_rule_user ON recipient_rule (target_user_id) WHERE target_user_id IS NOT NULL;
