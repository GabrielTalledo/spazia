-- Módulo alerting · LOTE-F3-05 (FE-100, F-02; OpenAPI 1.7.0). La regla decide si su alerta dispara la alarma local del nodo:
-- none (solo la plataforma), display (aviso en pantalla) o display_sound (pantalla y patrón sonoro).
-- Aditiva: las reglas existentes quedan en none y conservan su comportamiento.
ALTER TABLE alert_rule ADD COLUMN local_alarm text NOT NULL DEFAULT 'none';
ALTER TABLE alert_rule ADD CONSTRAINT ck_alert_rule_local_alarm CHECK (local_alarm IN ('none', 'display', 'display_sound'));
