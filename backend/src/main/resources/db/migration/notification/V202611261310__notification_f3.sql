-- Módulo notification · F3 (FE-108, FE-36, FE-30, FE-32, F-05; D-17, INV-10, DLT-015, CP-11, CP-37; SPEC-002 adenda 1.6.0).

-- Un aviso por persona, canal y episodio (CP-11, RF-13): el episodio es la alerta. uq_notification_dedup ya lo implica por source_id;
-- este índice lo fija sobre alert_id.
CREATE UNIQUE INDEX uq_notification_alert_recipient_channel ON notification (alert_id, recipient_id, channel)
    WHERE alert_id IS NOT NULL;

-- pending_budget ya es un estado (V1_09). retry_until fija el tope de 24 h del reintento por presupuesto agotado (D-17, CP-37); lo
-- asigna la aplicación al pasar a pending_budget (nulo en filas previas);
-- digest_id agrupa en un solo mensaje los avisos de una persona y canal de varios espacios (CP-11). Orígenes nuevos: difusión de
-- cierres y mantenimientos (FE-32), reporte programado con enlace (F-05) y boletín (FE-31).
ALTER TABLE notification
    ADD COLUMN retry_until timestamptz,
    ADD COLUMN digest_id uuid,
    DROP CONSTRAINT ck_notification_source,
    ADD CONSTRAINT ck_notification_source
        CHECK (source_kind IN ('alert', 'notice', 'reservation', 'system', 'closure', 'report', 'bulletin'));
CREATE INDEX ix_notification_digest ON notification (digest_id) WHERE digest_id IS NOT NULL;
-- Lectura masiva de la bandeja (FE-36): no leídas de una persona.
CREATE INDEX ix_notification_unread ON notification (recipient_id, created_at DESC) WHERE read_at IS NULL AND channel = 'platform';

-- Presupuesto diario de correo (D-17: 80 por día con Resend, DAT-02 puede fijar otro). Un día civil de America/Lima por fila; el
-- consumo es atómico: INSERT ... ON CONFLICT (day) DO UPDATE SET used = used + 1 WHERE used < daily_limit RETURNING used.
CREATE TABLE notification_email_budget (
    day date NOT NULL,
    daily_limit integer NOT NULL,
    used integer NOT NULL DEFAULT 0,
    updated_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT pk_notification_email_budget PRIMARY KEY (day),
    CONSTRAINT ck_notification_email_budget_limit CHECK (daily_limit BETWEEN 1 AND 10000),
    CONSTRAINT ck_notification_email_budget_used CHECK (used BETWEEN 0 AND daily_limit)
);

-- Canal preferido (FE-30). Sin fila rige la plataforma (DLT-015). Se conserva mientras la cuenta esté activa (03 §8).
CREATE TABLE channel_preference (
    app_user_id uuid NOT NULL,
    preferred_channel text NOT NULL,
    updated_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT pk_channel_preference PRIMARY KEY (app_user_id),
    CONSTRAINT fk_channel_preference_user FOREIGN KEY (app_user_id) REFERENCES app_user (app_user_id) ON DELETE CASCADE,
    CONSTRAINT ck_channel_preference_channel CHECK (preferred_channel IN ('platform', 'email'))
);

-- Consentimiento por canal con fecha (FE-30, FE-94). Solo se agrega: cada decisión es una fila y la vigente es la más reciente.
-- La plataforma no requiere consentimiento (INV-10); el correo solo se envía con consentimiento vigente (DLT-015).
CREATE TABLE notification_consent (
    notification_consent_id uuid NOT NULL,
    app_user_id uuid NOT NULL,
    channel text NOT NULL,
    granted boolean NOT NULL,
    decided_at timestamptz NOT NULL DEFAULT now(),
    notice_version text NOT NULL,
    CONSTRAINT pk_notification_consent PRIMARY KEY (notification_consent_id),
    CONSTRAINT fk_notification_consent_user FOREIGN KEY (app_user_id) REFERENCES app_user (app_user_id) ON DELETE CASCADE,
    CONSTRAINT ck_notification_consent_channel CHECK (channel IN ('email')),
    CONSTRAINT ck_notification_consent_notice CHECK (char_length(notice_version) BETWEEN 1 AND 40)
);
-- Consulta: decisión vigente por persona y canal.
CREATE INDEX ix_notification_consent_current ON notification_consent (app_user_id, channel, decided_at DESC);

-- Purga por lotes del presupuesto (90 días, DLT-025). La agenda la ejecuta la tarea purge del planificador (SD-09).
CREATE PROCEDURE purge_notification_email_budget(p_batch integer DEFAULT 1000)
LANGUAGE plpgsql AS $$
DECLARE
    n integer;
BEGIN
    LOOP
        DELETE FROM notification_email_budget
         WHERE ctid IN (SELECT ctid FROM notification_email_budget WHERE day < current_date - 90 LIMIT p_batch);
        GET DIAGNOSTICS n = ROW_COUNT;
        EXIT WHEN n = 0;
        COMMIT;
    END LOOP;
END
$$;
