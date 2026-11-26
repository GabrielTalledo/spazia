-- Módulo booking · F2 (SPEC-002 adenda 1.5.0, 02 FE-08): máximo de reservas por persona y día. Valor por defecto 1
-- [SUPUESTO de diseño: el maestro no fija la cifra; la edita operator]. X-03 y AP-10 revisados sin cambio: reservation,
-- calendar_slot y closure ya son NOT NULL salvo las marcas de transición, y uq_alert_open_rule ya es único parcial.
ALTER TABLE booking_policy ADD COLUMN max_per_day_per_user smallint NOT NULL DEFAULT 1;
ALTER TABLE booking_policy ADD CONSTRAINT ck_booking_policy_daily CHECK (max_per_day_per_user > 0);
