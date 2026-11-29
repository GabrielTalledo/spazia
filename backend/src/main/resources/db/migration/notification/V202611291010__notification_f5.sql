-- Módulo notification · F5 (SPEC-026 §2.3, SPEC-025 §2.2, SPEC-028 §2.3 y SPEC-029 §2.1, LOTE-F5-01): boletín programado,
-- aprobación de envíos masivos (> 200 destinatarios), encuestas anónimas y vínculo con Telegram. Migración aditiva sobre V1_09.
-- Anonimato de encuestas (FE-38): survey_response no guarda persona, sesión, IP ni hora; survey_participation solo
-- registra que la persona ya respondió, sin enlace a su respuesta.

ALTER TABLE notice
    DROP CONSTRAINT ck_notice_status,
    ADD CONSTRAINT ck_notice_status CHECK (status IN ('draft', 'published', 'archived', 'pending_approval')),
    DROP CONSTRAINT ck_notice_origin,
    ADD CONSTRAINT ck_notice_origin CHECK (origin IN ('manual', 'closure', 'task', 'assistant')),
    ADD COLUMN rejection_reason text,
    ADD CONSTRAINT ck_notice_rejection_reason CHECK (rejection_reason IS NULL OR char_length(rejection_reason) <= 500);

ALTER TABLE notification
    DROP CONSTRAINT ck_notification_channel,
    ADD CONSTRAINT ck_notification_channel CHECK (channel IN ('platform', 'email', 'telegram')),
    DROP CONSTRAINT ck_notification_source,
    ADD CONSTRAINT ck_notification_source CHECK (source_kind IN (
        'alert', 'notice', 'reservation', 'system', 'closure', 'report', 'bulletin', 'reminder', 'daily_ops', 'reservation_event',
        'waitlist_offer', 'reservation_released', 'series_conflict', 'event_registration', 'newsletter', 'send_approval', 'survey',
        'incident', 'work_item'));

CREATE TABLE newsletter (
    newsletter_id uuid NOT NULL,
    space_id uuid NOT NULL,
    title text NOT NULL,
    body text NOT NULL,
    audience jsonb NOT NULL,
    scheduled_task_id uuid NOT NULL,
    include_latest_bulletin boolean NOT NULL DEFAULT false,
    status text NOT NULL,
    created_by uuid NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    version integer NOT NULL DEFAULT 0,
    CONSTRAINT pk_newsletter PRIMARY KEY (newsletter_id),
    CONSTRAINT uq_newsletter_space_id UNIQUE (space_id, newsletter_id),
    CONSTRAINT uq_newsletter_task UNIQUE (scheduled_task_id),
    CONSTRAINT fk_newsletter_space FOREIGN KEY (space_id) REFERENCES space (space_id),
    CONSTRAINT fk_newsletter_user FOREIGN KEY (created_by) REFERENCES app_user (app_user_id),
    CONSTRAINT ck_newsletter_title CHECK (char_length(title) BETWEEN 1 AND 120),
    CONSTRAINT ck_newsletter_body CHECK (char_length(body) BETWEEN 1 AND 4000),
    CONSTRAINT ck_newsletter_audience CHECK (jsonb_typeof(audience) = 'object'),
    CONSTRAINT ck_newsletter_status CHECK (status IN ('active', 'cancelled'))
);
CREATE INDEX ix_newsletter_space ON newsletter (space_id, created_at DESC);

-- Una edición por ventana de la tarea (idempotencia del manejador newsletter, D-16).
CREATE TABLE newsletter_issue (
    issue_id uuid NOT NULL,
    newsletter_id uuid NOT NULL,
    space_id uuid NOT NULL,
    scheduled_for timestamptz NOT NULL,
    task_run_id uuid,
    status text NOT NULL,
    audience_count integer NOT NULL,
    sent_at timestamptz,
    CONSTRAINT pk_newsletter_issue PRIMARY KEY (issue_id),
    CONSTRAINT uq_newsletter_issue_window UNIQUE (newsletter_id, scheduled_for),
    CONSTRAINT fk_newsletter_issue_newsletter FOREIGN KEY (space_id, newsletter_id) REFERENCES newsletter (space_id, newsletter_id),
    CONSTRAINT ck_newsletter_issue_status CHECK (status IN ('pending_approval', 'sending', 'sent', 'rejected', 'expired', 'cancelled')),
    CONSTRAINT ck_newsletter_issue_audience CHECK (audience_count >= 0),
    CONSTRAINT ck_newsletter_issue_sent CHECK ((status = 'sent') = (sent_at IS NOT NULL))
);

-- Aprobación polimórfica: un aviso o una edición del boletín no se envía sin una fila 'approved' (R1).
CREATE TABLE send_approval (
    approval_id uuid NOT NULL,
    subject_kind text NOT NULL,
    subject_id uuid NOT NULL,
    space_id uuid NOT NULL,
    audience_count integer NOT NULL,
    requested_by uuid NOT NULL,
    requested_at timestamptz NOT NULL DEFAULT now(),
    status text NOT NULL,
    decided_by uuid,
    decided_at timestamptz,
    reason text,
    CONSTRAINT pk_send_approval PRIMARY KEY (approval_id),
    CONSTRAINT fk_send_approval_space FOREIGN KEY (space_id) REFERENCES space (space_id),
    CONSTRAINT fk_send_approval_requested_by FOREIGN KEY (requested_by) REFERENCES app_user (app_user_id),
    CONSTRAINT fk_send_approval_decided_by FOREIGN KEY (decided_by) REFERENCES app_user (app_user_id),
    CONSTRAINT ck_send_approval_subject CHECK (subject_kind IN ('notice', 'newsletter_issue')),
    CONSTRAINT ck_send_approval_audience CHECK (audience_count > 200),
    CONSTRAINT ck_send_approval_status CHECK (status IN ('pending', 'approved', 'rejected', 'expired')),
    CONSTRAINT ck_send_approval_decided CHECK ((status = 'pending') = (decided_at IS NULL)),
    CONSTRAINT ck_send_approval_reason CHECK (reason IS NULL OR char_length(reason) <= 500)
);
CREATE UNIQUE INDEX uq_send_approval_pending ON send_approval (subject_kind, subject_id) WHERE status = 'pending';
-- Consulta: bandeja de pendientes del admin, por antigüedad.
CREATE INDEX ix_send_approval_pending ON send_approval (requested_at) WHERE status = 'pending';

CREATE TABLE survey (
    survey_id uuid NOT NULL,
    space_id uuid NOT NULL,
    title text NOT NULL,
    status text NOT NULL,
    opens_at timestamptz,
    closes_at timestamptz,
    created_by uuid NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    version integer NOT NULL DEFAULT 0,
    CONSTRAINT pk_survey PRIMARY KEY (survey_id),
    CONSTRAINT uq_survey_space_id UNIQUE (space_id, survey_id),
    CONSTRAINT fk_survey_space FOREIGN KEY (space_id) REFERENCES space (space_id),
    CONSTRAINT fk_survey_user FOREIGN KEY (created_by) REFERENCES app_user (app_user_id),
    CONSTRAINT ck_survey_title CHECK (char_length(title) BETWEEN 1 AND 120),
    CONSTRAINT ck_survey_status CHECK (status IN ('draft', 'open', 'closed')),
    CONSTRAINT ck_survey_period CHECK (closes_at IS NULL OR opens_at IS NULL OR closes_at > opens_at)
);
CREATE INDEX ix_survey_space ON survey (space_id, status, created_at DESC);

CREATE TABLE survey_question (
    question_id uuid NOT NULL,
    survey_id uuid NOT NULL,
    space_id uuid NOT NULL,
    position smallint NOT NULL,
    kind text NOT NULL,
    prompt text NOT NULL,
    options text[],
    CONSTRAINT pk_survey_question PRIMARY KEY (question_id),
    CONSTRAINT uq_survey_question_position UNIQUE (survey_id, position),
    CONSTRAINT fk_survey_question_survey FOREIGN KEY (space_id, survey_id) REFERENCES survey (space_id, survey_id) ON DELETE CASCADE,
    CONSTRAINT ck_survey_question_position CHECK (position BETWEEN 1 AND 5),
    CONSTRAINT ck_survey_question_kind CHECK (kind IN ('single_choice', 'scale')),
    CONSTRAINT ck_survey_question_prompt CHECK (char_length(prompt) BETWEEN 1 AND 200),
    CONSTRAINT ck_survey_question_options CHECK ((kind = 'single_choice') = (options IS NOT NULL AND cardinality(options) BETWEEN 2 AND 6))
);

-- Anónima: response_id aleatorio (v4) y ninguna columna de persona, sesión, IP ni tiempo.
CREATE TABLE survey_response (
    response_id uuid NOT NULL,
    survey_id uuid NOT NULL,
    space_id uuid NOT NULL,
    answers jsonb NOT NULL,
    CONSTRAINT pk_survey_response PRIMARY KEY (response_id),
    CONSTRAINT fk_survey_response_survey FOREIGN KEY (space_id, survey_id) REFERENCES survey (space_id, survey_id) ON DELETE CASCADE,
    CONSTRAINT ck_survey_response_answers CHECK (jsonb_typeof(answers) = 'object')
);
CREATE INDEX ix_survey_response_survey ON survey_response (survey_id);

-- Se inserta en la misma transacción que la respuesta; la PK rechaza la segunda (409). Sin hora ni enlace a la respuesta.
CREATE TABLE survey_participation (
    survey_id uuid NOT NULL,
    app_user_id uuid NOT NULL,
    space_id uuid NOT NULL,
    CONSTRAINT pk_survey_participation PRIMARY KEY (survey_id, app_user_id),
    CONSTRAINT fk_survey_participation_survey FOREIGN KEY (space_id, survey_id) REFERENCES survey (space_id, survey_id) ON DELETE CASCADE,
    CONSTRAINT fk_survey_participation_user FOREIGN KEY (app_user_id) REFERENCES app_user (app_user_id) ON DELETE CASCADE
);

-- Vínculo del operador con su chat (ADR-0027); se borra al desvincular y al suprimir la cuenta (ARCO).
CREATE TABLE telegram_link (
    app_user_id uuid NOT NULL,
    chat_id bigint NOT NULL,
    linked_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT pk_telegram_link PRIMARY KEY (app_user_id),
    CONSTRAINT uq_telegram_link_chat UNIQUE (chat_id),
    CONSTRAINT fk_telegram_link_user FOREIGN KEY (app_user_id) REFERENCES app_user (app_user_id) ON DELETE CASCADE
);

-- Código de un uso: se guarda solo su SHA-256; a lo sumo uno vigente por persona; purga a las 24 h.
CREATE TABLE telegram_link_code (
    code_hash bytea NOT NULL,
    app_user_id uuid NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    expires_at timestamptz NOT NULL,
    consumed_at timestamptz,
    CONSTRAINT pk_telegram_link_code PRIMARY KEY (code_hash),
    CONSTRAINT fk_telegram_link_code_user FOREIGN KEY (app_user_id) REFERENCES app_user (app_user_id) ON DELETE CASCADE,
    CONSTRAINT ck_telegram_link_code_hash CHECK (octet_length(code_hash) = 32),
    CONSTRAINT ck_telegram_link_code_expiry CHECK (expires_at > created_at)
);
CREATE UNIQUE INDEX uq_telegram_link_code_open ON telegram_link_code (app_user_id) WHERE consumed_at IS NULL;
CREATE INDEX ix_telegram_link_code_expiry ON telegram_link_code (expires_at);

-- Cursor del sondeo getUpdates (una sola fila).
CREATE TABLE telegram_poll_state (
    id smallint NOT NULL,
    last_update_id bigint NOT NULL,
    polled_at timestamptz NOT NULL,
    CONSTRAINT pk_telegram_poll_state PRIMARY KEY (id),
    CONSTRAINT ck_telegram_poll_state_single CHECK (id = 1)
);

CREATE PROCEDURE purge_telegram_link_code(p_batch integer DEFAULT 1000)
LANGUAGE plpgsql AS $$
DECLARE
    n integer;
BEGIN
    LOOP
        DELETE FROM telegram_link_code
         WHERE ctid IN (SELECT ctid FROM telegram_link_code WHERE expires_at < now() - interval '24 hours' LIMIT p_batch);
        GET DIAGNOSTICS n = ROW_COUNT;
        EXIT WHEN n = 0;
        COMMIT;
    END LOOP;
END
$$;

-- spazia_schedule ya no existe (V1_15): se agenda solo si pg_cron está instalado.
DO $$
BEGIN
    IF to_regnamespace('cron') IS NOT NULL THEN
        PERFORM cron.schedule('spazia_purge_telegram_link_code', '25 * * * *', 'CALL public.purge_telegram_link_code()');
    END IF;
END
$$;
