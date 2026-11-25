-- Módulo alerting · data-model §3.6: alert_rule, alert, recipient_rule.
-- Una alerta abierta por regla (uq_alert_open_rule, AP-10) y la severidad alta nunca se silencia (ck_alert_silence, DLT-015).

CREATE TABLE alert_rule (
    alert_rule_id uuid NOT NULL,
    space_id uuid NOT NULL,
    source text NOT NULL,
    variable_id smallint,
    operator text NOT NULL,
    threshold_low real,
    threshold_high real,
    hold_seconds integer NOT NULL,
    hysteresis real NOT NULL,
    severity text NOT NULL,
    escalation_minutes smallint NOT NULL DEFAULT 30,
    enabled boolean NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT pk_alert_rule PRIMARY KEY (alert_rule_id),
    CONSTRAINT uq_alert_rule_space_id UNIQUE (space_id, alert_rule_id),
    CONSTRAINT fk_alert_rule_space FOREIGN KEY (space_id) REFERENCES space (space_id),
    CONSTRAINT fk_alert_rule_space_variable FOREIGN KEY (space_id, variable_id) REFERENCES space_variable (space_id, variable_id),
    CONSTRAINT ck_alert_rule_source CHECK (source IN ('variable', 'node_silence')),
    CONSTRAINT ck_alert_rule_variable CHECK ((source = 'variable') = (variable_id IS NOT NULL)),
    CONSTRAINT ck_alert_rule_operator CHECK (operator IN ('above', 'below', 'outside')),
    -- Umbrales según el operador [SUPUESTO]: above usa threshold_high, below usa threshold_low y outside ambos con low < high.
    CONSTRAINT ck_alert_rule_threshold CHECK (
        source <> 'variable'
        OR (operator = 'above' AND threshold_high IS NOT NULL)
        OR (operator = 'below' AND threshold_low IS NOT NULL)
        OR (operator = 'outside' AND threshold_low IS NOT NULL AND threshold_high IS NOT NULL AND threshold_low < threshold_high)),
    CONSTRAINT ck_alert_rule_hold CHECK (hold_seconds >= 0),
    CONSTRAINT ck_alert_rule_severity CHECK (severity IN ('low', 'medium', 'high')),
    CONSTRAINT ck_alert_rule_escalation CHECK (escalation_minutes BETWEEN 5 AND 120)
);

CREATE TABLE alert (
    alert_id uuid NOT NULL,
    space_id uuid NOT NULL,
    alert_rule_id uuid NOT NULL,
    state text NOT NULL,
    severity text NOT NULL,
    opened_at timestamptz NOT NULL,
    trigger_value real,
    acknowledged_at timestamptz,
    acknowledged_by uuid,
    closing_since timestamptz,
    closed_at timestamptz,
    silenced_until timestamptz,
    escalated_at timestamptz,
    updated_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT pk_alert PRIMARY KEY (alert_id),
    CONSTRAINT uq_alert_space_id UNIQUE (space_id, alert_id),
    CONSTRAINT fk_alert_rule FOREIGN KEY (space_id, alert_rule_id) REFERENCES alert_rule (space_id, alert_rule_id),
    CONSTRAINT ck_alert_state CHECK (state IN ('open', 'acknowledged', 'closing', 'closed')),
    CONSTRAINT ck_alert_severity CHECK (severity IN ('low', 'medium', 'high')),
    CONSTRAINT ck_alert_silence CHECK (silenced_until IS NULL OR severity <> 'high')
);
CREATE INDEX ix_alert_active ON alert (space_id, opened_at DESC, alert_id) WHERE state <> 'closed';
CREATE UNIQUE INDEX uq_alert_open_rule ON alert (space_id, alert_rule_id) WHERE state <> 'closed';

CREATE TABLE recipient_rule (
    recipient_rule_id uuid NOT NULL,
    space_id uuid NOT NULL,
    stage text NOT NULL,
    min_severity text NOT NULL,
    target_role text NOT NULL,
    channel text NOT NULL,
    quiet_start time NOT NULL DEFAULT '22:00',
    quiet_end time NOT NULL DEFAULT '07:00',
    enabled boolean NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT pk_recipient_rule PRIMARY KEY (recipient_rule_id),
    CONSTRAINT uq_recipient_rule_space_id UNIQUE (space_id, recipient_rule_id),
    CONSTRAINT fk_recipient_rule_space FOREIGN KEY (space_id) REFERENCES space (space_id),
    CONSTRAINT ck_recipient_rule_stage CHECK (stage IN ('initial', 'escalation')),
    CONSTRAINT ck_recipient_rule_severity CHECK (min_severity IN ('low', 'medium', 'high')),
    CONSTRAINT ck_recipient_rule_role CHECK (target_role IN ('operator', 'admin')),
    CONSTRAINT ck_recipient_rule_channel CHECK (channel IN ('platform', 'email'))
);
