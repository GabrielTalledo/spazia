-- Módulo assistant · F5 (SPEC-028 §2.3, LOTE-F5-01; INV-09, DLT-047): acciones propuestas por el asistente que solo se
-- ejecutan cuando la persona que las originó las confirma. El efecto lo aplica el módulo destino por su interfaz pública.
CREATE TABLE ai_proposed_action (
    action_id uuid NOT NULL,
    app_user_id uuid NOT NULL,
    ai_conversation_id uuid NOT NULL,
    space_id uuid NOT NULL,
    tool_id text NOT NULL,
    kind text NOT NULL,
    status text NOT NULL DEFAULT 'pending',
    params jsonb NOT NULL,
    params_hash text NOT NULL,
    summary jsonb NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    expires_at timestamptz NOT NULL,
    decided_by uuid,
    decided_at timestamptz,
    result_kind text,
    result_ref uuid,
    failure_code text,
    CONSTRAINT pk_ai_proposed_action PRIMARY KEY (action_id),
    CONSTRAINT fk_ai_proposed_action_user FOREIGN KEY (app_user_id) REFERENCES app_user (app_user_id),
    CONSTRAINT fk_ai_proposed_action_conversation FOREIGN KEY (ai_conversation_id)
        REFERENCES ai_conversation (ai_conversation_id),
    CONSTRAINT fk_ai_proposed_action_space FOREIGN KEY (space_id) REFERENCES space (space_id),
    CONSTRAINT fk_ai_proposed_action_decided_by FOREIGN KEY (decided_by) REFERENCES app_user (app_user_id),
    CONSTRAINT ck_ai_proposed_action_tool CHECK (tool_id IN ('T-21', 'T-22', 'T-23', 'T-24')),
    CONSTRAINT ck_ai_proposed_action_kind CHECK (kind IN ('notice', 'work_item', 'display_message', 'reservation_create',
        'reservation_cancel', 'space_closure')),
    CONSTRAINT ck_ai_proposed_action_status CHECK (status IN ('pending', 'confirmed', 'rejected', 'expired', 'failed')),
    -- Forma canónica de params: claves ordenadas y horas en UTC; params_hash es su SHA-256 en hexadecimal.
    CONSTRAINT ck_ai_proposed_action_params CHECK (jsonb_typeof(params) = 'object' AND octet_length(params::text) <= 4096),
    CONSTRAINT ck_ai_proposed_action_params_hash CHECK (params_hash ~ '^[0-9a-f]{64}$'),
    CONSTRAINT ck_ai_proposed_action_expiry CHECK (expires_at > created_at),
    CONSTRAINT ck_ai_proposed_action_result_kind CHECK (
        result_kind IS NULL OR result_kind IN ('notice', 'work_item', 'display_message', 'reservation', 'closure')),
    CONSTRAINT ck_ai_proposed_action_failure_code CHECK (failure_code IS NULL OR failure_code IN ('slot_taken',
        'policy_violation', 'cancellation_window_passed', 'closure_conflict', 'out_of_scope', 'role_changed',
        'target_not_found', 'node_unavailable', 'params_mismatch')),
    CONSTRAINT ck_ai_proposed_action_decided CHECK ((status = 'pending') = (decided_at IS NULL)),
    CONSTRAINT ck_ai_proposed_action_confirmed CHECK (status <> 'confirmed' OR result_ref IS NOT NULL),
    CONSTRAINT ck_ai_proposed_action_failed CHECK ((status = 'failed') = (failure_code IS NOT NULL))
);
-- Consulta: cuota de 3 pendientes por persona.
CREATE INDEX ix_ai_proposed_action_pending ON ai_proposed_action (app_user_id) WHERE status = 'pending';
-- Consulta: bandeja de propuestas de la persona, recientes primero.
CREATE INDEX ix_ai_proposed_action_user ON ai_proposed_action (app_user_id, created_at DESC);
-- Consulta: cuota diaria de confirmaciones (día civil de Lima).
CREATE INDEX ix_ai_proposed_action_decided ON ai_proposed_action (decided_by, decided_at)
    WHERE status IN ('confirmed', 'failed');
-- Consulta: vencimiento de pendientes.
CREATE INDEX ix_ai_proposed_action_expiry ON ai_proposed_action (expires_at) WHERE status = 'pending';

-- Ajustes del asistente editables por admin (R19, R20): vigencia y cuotas de las propuestas [SUPUESTO].
ALTER TABLE ai_settings
    ADD COLUMN proposal_ttl_minutes smallint NOT NULL DEFAULT 10,
    ADD COLUMN max_pending_proposals smallint NOT NULL DEFAULT 3,
    ADD COLUMN user_daily_confirmations smallint NOT NULL DEFAULT 5,
    ADD COLUMN staff_daily_confirmations smallint NOT NULL DEFAULT 20,
    ADD CONSTRAINT ck_ai_settings_proposal_ttl CHECK (proposal_ttl_minutes BETWEEN 1 AND 60),
    ADD CONSTRAINT ck_ai_settings_max_pending CHECK (max_pending_proposals BETWEEN 1 AND 10),
    ADD CONSTRAINT ck_ai_settings_user_confirmations CHECK (user_daily_confirmations BETWEEN 0 AND 50),
    ADD CONSTRAINT ck_ai_settings_staff_confirmations CHECK (staff_daily_confirmations BETWEEN 0 AND 200);
