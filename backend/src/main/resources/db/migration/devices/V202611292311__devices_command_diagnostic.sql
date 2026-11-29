-- Módulo devices · clase de orden diagnostic (LOTE-F5-07, ADR-0025, SPEC-030 §2.3): los siete diagnósticos de la sesión de
-- mantenimiento se guardan con su propia clase (vigencia 60 s, un reenvío). Migración aditiva: amplía el CHECK de la clase.
ALTER TABLE command
    DROP CONSTRAINT ck_command_class,
    ADD CONSTRAINT ck_command_class CHECK (class IN ('interactive', 'maintenance', 'diagnostic'));
