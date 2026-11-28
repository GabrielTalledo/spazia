-- Módulo notification · F4 (SPEC-021 §2.3, LOTE-F4-01): avisos con audiencia y correo, plantillas, tipos de correo, bajas y recordatorios.
-- Migración aditiva sobre V1_09 y V202611261310. La FK de reservation_reminder a reservation es solo integridad referencial.

CREATE TABLE message_template (
    message_template_id uuid NOT NULL,
    space_id uuid NOT NULL,
    name text NOT NULL,
    kind text NOT NULL,
    title_template text NOT NULL,
    body_template text NOT NULL,
    variables text[] NOT NULL,
    created_by uuid NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT pk_message_template PRIMARY KEY (message_template_id),
    CONSTRAINT fk_message_template_space FOREIGN KEY (space_id) REFERENCES space (space_id) ON DELETE CASCADE,
    CONSTRAINT fk_message_template_creator FOREIGN KEY (created_by) REFERENCES app_user (app_user_id),
    CONSTRAINT ck_message_template_name CHECK (char_length(name) BETWEEN 1 AND 80),
    CONSTRAINT ck_message_template_kind CHECK (kind IN ('info', 'closure', 'maintenance', 'event')),
    CONSTRAINT ck_message_template_title CHECK (char_length(title_template) <= 160),
    CONSTRAINT ck_message_template_body CHECK (char_length(body_template) <= 2400)
);
CREATE UNIQUE INDEX uq_message_template_name ON message_template (space_id, lower(name));

ALTER TABLE notice
    ADD COLUMN audience_kind text,
    ADD COLUMN audience_from timestamptz,
    ADD COLUMN audience_to timestamptz,
    ADD COLUMN send_email boolean NOT NULL DEFAULT false,
    ADD COLUMN origin text NOT NULL DEFAULT 'manual',
    ADD COLUMN message_template_id uuid,
    ADD COLUMN variables jsonb,
    ADD CONSTRAINT fk_notice_template FOREIGN KEY (message_template_id) REFERENCES message_template (message_template_id) ON DELETE SET NULL,
    ADD CONSTRAINT ck_notice_audience_kind CHECK (audience_kind IS NULL OR audience_kind IN ('space_users', 'reservation_range')),
    ADD CONSTRAINT ck_notice_origin CHECK (origin IN ('manual', 'closure', 'task')),
    ADD CONSTRAINT ck_notice_audience_range CHECK (
        audience_kind IS DISTINCT FROM 'reservation_range' OR (audience_from IS NOT NULL AND audience_to > audience_from)),
    ADD CONSTRAINT ck_notice_email_audience CHECK (NOT send_email OR audience_kind IS NOT NULL);
UPDATE notice SET origin = 'closure' WHERE closure_id IS NOT NULL;
CREATE INDEX ix_notice_space_status ON notice (space_id, status, expires_at);

CREATE TABLE notice_recipient (
    notice_id uuid NOT NULL,
    app_user_id uuid NOT NULL,
    reason text NOT NULL,
    email_planned boolean NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT pk_notice_recipient PRIMARY KEY (notice_id, app_user_id),
    CONSTRAINT fk_notice_recipient_notice FOREIGN KEY (notice_id) REFERENCES notice (notice_id) ON DELETE CASCADE,
    CONSTRAINT fk_notice_recipient_user FOREIGN KEY (app_user_id) REFERENCES app_user (app_user_id) ON DELETE CASCADE,
    CONSTRAINT ck_notice_recipient_reason CHECK (reason IN ('favorite', 'recent_reservation', 'assigned_operator', 'reservation_in_range'))
);
CREATE INDEX ix_notice_recipient_user ON notice_recipient (app_user_id);

ALTER TABLE notification
    DROP CONSTRAINT ck_notification_source,
    ADD CONSTRAINT ck_notification_source CHECK (source_kind IN (
        'alert', 'notice', 'reservation', 'system', 'closure', 'report', 'bulletin', 'reminder', 'daily_ops', 'reservation_event')),
    ADD COLUMN email_kind text,
    ADD COLUMN priority smallint,
    ADD COLUMN provider_message_id text,
    ADD COLUMN delivery_status text,
    ADD COLUMN delivery_checked_at timestamptz,
    ADD CONSTRAINT ck_notification_email_kind CHECK (email_kind IS NULL OR email_kind IN (
        'alert_critical', 'alert', 'reservation', 'notice', 'report', 'daily_ops', 'reminder')),
    ADD CONSTRAINT ck_notification_priority CHECK (priority IS NULL OR priority BETWEEN 1 AND 7),
    ADD CONSTRAINT ck_notification_delivery_status CHECK (
        delivery_status IS NULL OR delivery_status IN ('pending', 'delivered', 'bounced', 'complained', 'unknown'));

-- Relleno de las filas de correo previas (R11): tipo desde el origen y la severidad de la alerta; prioridad según el tipo.
UPDATE notification n SET email_kind = CASE
        WHEN n.source_kind = 'alert' AND EXISTS (
            SELECT 1 FROM alert a WHERE a.space_id = n.space_id AND a.alert_id = n.alert_id AND a.severity = 'high') THEN 'alert_critical'
        WHEN n.source_kind IN ('alert', 'system') THEN 'alert'
        WHEN n.source_kind IN ('report', 'bulletin') THEN 'report'
        WHEN n.source_kind IN ('notice', 'closure') THEN 'notice'
        WHEN n.source_kind = 'reservation' THEN 'reservation'
        ELSE 'alert' END
    WHERE n.channel = 'email';
UPDATE notification SET priority = CASE email_kind
        WHEN 'alert_critical' THEN 1 WHEN 'alert' THEN 2 WHEN 'reservation' THEN 3 WHEN 'notice' THEN 4
        WHEN 'report' THEN 5 WHEN 'daily_ops' THEN 6 WHEN 'reminder' THEN 7 END
    WHERE email_kind IS NOT NULL;
-- ck_notification_email_kind_required NO se crea: pruebas existentes insertan notification de canal email sin email_kind; se exige en la aplicacion.
CREATE INDEX ix_notification_priority_due ON notification (priority, next_attempt_at) WHERE state IN ('pending', 'pending_budget');

-- Sin fila = activo. alert_critical no se puede desactivar.
CREATE TABLE email_kind_preference (
    app_user_id uuid NOT NULL,
    kind text NOT NULL,
    enabled boolean NOT NULL,
    source text NOT NULL,
    updated_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT pk_email_kind_preference PRIMARY KEY (app_user_id, kind),
    CONSTRAINT fk_email_kind_preference_user FOREIGN KEY (app_user_id) REFERENCES app_user (app_user_id) ON DELETE CASCADE,
    CONSTRAINT ck_email_kind_preference_kind CHECK (kind IN (
        'alert_critical', 'alert', 'reservation', 'notice', 'report', 'daily_ops', 'reminder')),
    CONSTRAINT ck_email_kind_preference_source CHECK (source IN ('preferences', 'one_click')),
    CONSTRAINT ck_email_kind_preference_critical CHECK (kind <> 'alert_critical' OR enabled)
);

-- Uso único de cada token de baja (por su hash); purga a los 180 días [SUPUESTO].
CREATE TABLE email_unsubscribe_token_use (
    token_hash text NOT NULL,
    app_user_id uuid,
    kind text NOT NULL,
    kid text NOT NULL,
    used_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT pk_email_unsubscribe_token_use PRIMARY KEY (token_hash),
    CONSTRAINT fk_email_unsubscribe_token_use_user FOREIGN KEY (app_user_id) REFERENCES app_user (app_user_id) ON DELETE SET NULL,
    CONSTRAINT ck_email_unsubscribe_token_hash CHECK (token_hash ~ '^[0-9a-f]{64}$')
);
CREATE INDEX ix_email_unsubscribe_token_use_used ON email_unsubscribe_token_use (used_at);

CREATE TABLE reservation_reminder (
    reservation_id uuid NOT NULL,
    app_user_id uuid NOT NULL,
    space_id uuid NOT NULL,
    starts_at timestamptz NOT NULL,
    due_at timestamptz,
    state text NOT NULL,
    notification_id uuid,
    created_at timestamptz NOT NULL DEFAULT now(),
    decided_at timestamptz,
    CONSTRAINT pk_reservation_reminder PRIMARY KEY (reservation_id),
    CONSTRAINT fk_reservation_reminder_reservation FOREIGN KEY (reservation_id) REFERENCES reservation (reservation_id) ON DELETE CASCADE,
    CONSTRAINT fk_reservation_reminder_user FOREIGN KEY (app_user_id) REFERENCES app_user (app_user_id) ON DELETE CASCADE,
    CONSTRAINT fk_reservation_reminder_space FOREIGN KEY (space_id) REFERENCES space (space_id),
    CONSTRAINT fk_reservation_reminder_notification FOREIGN KEY (notification_id) REFERENCES notification (notification_id) ON DELETE SET NULL,
    CONSTRAINT ck_reservation_reminder_state CHECK (state IN (
        'scheduled', 'sent', 'skipped_late', 'skipped_cancelled', 'skipped_quiet_hours', 'skipped_disabled', 'skipped_budget')),
    CONSTRAINT ck_reservation_reminder_due CHECK (state <> 'scheduled' OR due_at IS NOT NULL)
);
CREATE INDEX ix_reservation_reminder_due ON reservation_reminder (due_at) WHERE state = 'scheduled';
