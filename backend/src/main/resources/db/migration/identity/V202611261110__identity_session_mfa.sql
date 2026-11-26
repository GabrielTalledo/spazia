-- Módulo identity · F2 (SPEC-003 R8, R11): estado del segundo factor por sesión. Migración aditiva.
-- totp_pending: la sesión del administrador emitida por el ingreso no da acceso hasta validar el código (03 D-09).
-- mfa_verified_at: instante de la última validación, para la revalidación de 10 min de las acciones sensibles (R11).
ALTER TABLE user_session ADD COLUMN totp_pending boolean NOT NULL DEFAULT false;
ALTER TABLE user_session ADD COLUMN mfa_verified_at timestamptz;
ALTER TABLE user_session ADD CONSTRAINT ck_user_session_mfa_state CHECK (NOT (totp_pending AND mfa_verified));
