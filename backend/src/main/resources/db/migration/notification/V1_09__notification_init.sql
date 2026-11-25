-- Módulo notification · data-model §3.7: notification (outbox, INV-10), notice y la purga de notificaciones (§5).
-- uq_notification_dedup deja una notificación por origen, destinatario y canal; el escalamiento omite los pares ya notificados.

CREATE TABLE notification (
    notification_id uuid NOT NULL,
    space_id uuid NOT NULL,
    source_kind text NOT NULL,
    source_id uuid NOT NULL,
    alert_id uuid,
    recipient_id uuid NOT NULL,
    recipient_rule_id uuid,
    stage text NOT NULL,
    channel text NOT NULL,
    state text NOT NULL,
    attempts smallint NOT NULL DEFAULT 0,
    next_attempt_at timestamptz NOT NULL,
    template_code text NOT NULL,
    payload jsonb NOT NULL,
    sent_at timestamptz,
    read_at timestamptz,
    last_error text,
    created_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT pk_notification PRIMARY KEY (notification_id),
    CONSTRAINT fk_notification_space FOREIGN KEY (space_id) REFERENCES space (space_id),
    CONSTRAINT fk_notification_alert FOREIGN KEY (space_id, alert_id) REFERENCES alert (space_id, alert_id),
    CONSTRAINT fk_notification_recipient FOREIGN KEY (recipient_id) REFERENCES app_user (app_user_id),
    CONSTRAINT fk_notification_rule FOREIGN KEY (space_id, recipient_rule_id) REFERENCES recipient_rule (space_id, recipient_rule_id),
    CONSTRAINT uq_notification_dedup UNIQUE (source_kind, source_id, recipient_id, channel),
    CONSTRAINT ck_notification_source CHECK (source_kind IN ('alert', 'notice', 'reservation', 'system')),
    CONSTRAINT ck_notification_alert CHECK ((source_kind = 'alert') = (alert_id IS NOT NULL)),
    CONSTRAINT ck_notification_stage CHECK (stage IN ('initial', 'escalation')),
    CONSTRAINT ck_notification_channel CHECK (channel IN ('platform', 'email')),
    CONSTRAINT ck_notification_state CHECK (state IN ('pending', 'pending_budget', 'sending', 'sent', 'failed', 'cancelled')),
    CONSTRAINT ck_notification_attempts CHECK (attempts BETWEEN 0 AND 3)
);
CREATE INDEX ix_notification_due ON notification (next_attempt_at) WHERE state IN ('pending', 'pending_budget');
CREATE INDEX ix_notification_recipient ON notification (recipient_id, created_at DESC);

CREATE TABLE notice (
    notice_id uuid NOT NULL,
    space_id uuid NOT NULL,
    kind text NOT NULL,
    title text NOT NULL,
    body text NOT NULL,
    closure_id uuid,
    status text NOT NULL,
    published_at timestamptz,
    expires_at timestamptz,
    created_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT pk_notice PRIMARY KEY (notice_id),
    CONSTRAINT fk_notice_space FOREIGN KEY (space_id) REFERENCES space (space_id),
    CONSTRAINT fk_notice_closure FOREIGN KEY (space_id, closure_id) REFERENCES closure (space_id, closure_id),
    CONSTRAINT ck_notice_kind CHECK (kind IN ('info', 'closure', 'maintenance', 'event')),
    CONSTRAINT ck_notice_status CHECK (status IN ('draft', 'published', 'archived'))
);
CREATE INDEX ix_notice_published ON notice (space_id, published_at DESC) WHERE status = 'published';

-- Purga por lotes: notificaciones en estado final con más de 90 días (data-model §5 [SUPUESTO]).
CREATE PROCEDURE purge_notification(p_batch integer DEFAULT 1000)
LANGUAGE plpgsql AS $$
DECLARE
    n integer;
BEGIN
    LOOP
        DELETE FROM notification
         WHERE ctid IN (SELECT ctid FROM notification
                         WHERE state IN ('sent', 'failed', 'cancelled') AND created_at < now() - interval '90 days'
                         LIMIT p_batch);
        GET DIAGNOSTICS n = ROW_COUNT;
        EXIT WHEN n = 0;
        COMMIT;
    END LOOP;
END
$$;
SELECT spazia_schedule('spazia_purge_notification', '14 * * * *', 'CALL public.purge_notification()');
