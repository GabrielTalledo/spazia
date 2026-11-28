-- Módulo devices · F4 (SPEC-023 §2.1 E y SPEC-024 §2.1 E, LOTE-F4-01): modelos y agentes firmados, despliegues escalonados, vencimiento de
-- certificados y vista instantánea. Un solo archivo del módulo para F4. snapshot_request no guarda imagen alguna (INV-07).

ALTER TABLE model_version
    ADD COLUMN format text NOT NULL DEFAULT 'ncnn',
    ADD COLUMN size_bytes bigint,
    ADD COLUMN min_agent_version text,
    ADD COLUMN source_weights_sha256 text,
    ADD COLUMN metrics jsonb,
    ADD COLUMN manifest bytea,
    ADD COLUMN signature bytea,
    ADD COLUMN signature_verified_at timestamptz,
    ADD COLUMN artifact_status text NOT NULL DEFAULT 'awaiting_upload',
    ADD COLUMN artifact_verified_at timestamptz,
    ADD COLUMN counter integer,
    ADD COLUMN approved_by uuid,
    ADD COLUMN approved_at timestamptz,
    ADD COLUMN retired_at timestamptz;
UPDATE model_version m SET counter = r.n
    FROM (SELECT model_version_id, row_number() OVER (ORDER BY created_at, model_version_id) AS n FROM model_version) r
    WHERE m.model_version_id = r.model_version_id;
ALTER TABLE model_version
    ALTER COLUMN counter SET NOT NULL,
    ADD CONSTRAINT uq_model_version_counter UNIQUE (counter),
    ADD CONSTRAINT ck_model_version_format CHECK (format = 'ncnn'),
    ADD CONSTRAINT ck_model_version_size CHECK (size_bytes IS NULL OR size_bytes BETWEEN 1 AND 104857600),
    ADD CONSTRAINT ck_model_version_source_hash CHECK (source_weights_sha256 IS NULL OR source_weights_sha256 ~ '^[0-9a-f]{64}$'),
    ADD CONSTRAINT ck_model_version_signature CHECK (signature IS NULL OR octet_length(signature) = 64),
    ADD CONSTRAINT ck_model_version_signed CHECK ((signature IS NULL) = (signature_verified_at IS NULL)),
    ADD CONSTRAINT ck_model_version_artifact CHECK (artifact_status IN ('awaiting_upload', 'verified', 'mismatch')),
    -- Las filas previas a F4 (p. ej. el modelo del nodo emulado) quedan; toda fila nueva o modificada cumple.
    ADD CONSTRAINT ck_model_version_approved CHECK (
        status <> 'approved' OR (metrics IS NOT NULL AND signature_verified_at IS NOT NULL AND artifact_status = 'verified'
                                 AND approved_by IS NOT NULL AND approved_at IS NOT NULL AND manifest IS NOT NULL)) NOT VALID,
    ADD CONSTRAINT fk_model_version_approved_by FOREIGN KEY (approved_by) REFERENCES app_user (app_user_id);

CREATE TABLE agent_release (
    agent_release_id uuid NOT NULL,
    version text NOT NULL,
    artifact_key text NOT NULL,
    size_bytes bigint NOT NULL,
    sha256 text NOT NULL,
    min_agent_version text NOT NULL,
    manifest bytea NOT NULL,
    signature bytea,
    signature_verified_at timestamptz,
    artifact_status text NOT NULL DEFAULT 'awaiting_upload',
    artifact_verified_at timestamptz,
    counter integer NOT NULL,
    status text NOT NULL DEFAULT 'candidate',
    approved_by uuid,
    approved_at timestamptz,
    created_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT pk_agent_release PRIMARY KEY (agent_release_id),
    CONSTRAINT uq_agent_release_version UNIQUE (version),
    CONSTRAINT uq_agent_release_counter UNIQUE (counter),
    CONSTRAINT fk_agent_release_approved_by FOREIGN KEY (approved_by) REFERENCES app_user (app_user_id),
    CONSTRAINT ck_agent_release_sha256 CHECK (sha256 ~ '^[0-9a-f]{64}$'),
    CONSTRAINT ck_agent_release_size CHECK (size_bytes BETWEEN 1 AND 104857600),
    CONSTRAINT ck_agent_release_signature CHECK (signature IS NULL OR octet_length(signature) = 64),
    CONSTRAINT ck_agent_release_signed CHECK ((signature IS NULL) = (signature_verified_at IS NULL)),
    CONSTRAINT ck_agent_release_artifact CHECK (artifact_status IN ('awaiting_upload', 'verified', 'mismatch')),
    CONSTRAINT ck_agent_release_status CHECK (status IN ('candidate', 'approved', 'retired')),
    CONSTRAINT ck_agent_release_approved CHECK (
        status <> 'approved' OR (signature_verified_at IS NOT NULL AND artifact_status = 'verified'
                                 AND approved_by IS NOT NULL AND approved_at IS NOT NULL))
);

-- space_id nulo = rollout de flota de admin (se añade a la lista cerrada de data-model.md).
CREATE TABLE model_rollout (
    rollout_id uuid NOT NULL,
    model_version_id uuid NOT NULL,
    operation text NOT NULL,
    canary_node_id uuid NOT NULL,
    state text NOT NULL DEFAULT 'canary',
    abort_reason text,
    canary_job_id text,
    rest_job_id text,
    requested_by uuid NOT NULL,
    space_id uuid,
    created_at timestamptz NOT NULL DEFAULT now(),
    finished_at timestamptz,
    CONSTRAINT pk_model_rollout PRIMARY KEY (rollout_id),
    CONSTRAINT fk_model_rollout_model FOREIGN KEY (model_version_id) REFERENCES model_version (model_version_id),
    CONSTRAINT fk_model_rollout_canary FOREIGN KEY (canary_node_id) REFERENCES node (node_id),
    CONSTRAINT fk_model_rollout_user FOREIGN KEY (requested_by) REFERENCES app_user (app_user_id),
    CONSTRAINT fk_model_rollout_space FOREIGN KEY (space_id) REFERENCES space (space_id),
    CONSTRAINT ck_model_rollout_operation CHECK (operation IN ('deploy_model', 'rollback_model')),
    CONSTRAINT ck_model_rollout_state CHECK (state IN ('canary', 'rolling', 'succeeded', 'aborted', 'failed')),
    CONSTRAINT ck_model_rollout_abort CHECK (abort_reason IS NULL OR abort_reason IN ('canary_failed', 'failure_ratio', 'manual', 'timeout')),
    CONSTRAINT ck_model_rollout_finished CHECK ((state IN ('canary', 'rolling')) = (finished_at IS NULL)),
    CONSTRAINT ck_model_rollout_aborted CHECK ((state = 'aborted') = (abort_reason IS NOT NULL))
);
CREATE INDEX ix_model_rollout_open ON model_rollout (created_at) WHERE finished_at IS NULL;

ALTER TABLE model_deployment
    ADD COLUMN rollout_id uuid,
    ADD COLUMN operation text NOT NULL DEFAULT 'deploy_model',
    ADD COLUMN result_code text,
    ADD COLUMN job_execution_status text,
    ADD CONSTRAINT fk_model_deployment_rollout FOREIGN KEY (rollout_id) REFERENCES model_rollout (rollout_id),
    DROP CONSTRAINT ck_model_deployment_status,
    ADD CONSTRAINT ck_model_deployment_status CHECK (status IN (
        'pending', 'deploying', 'active', 'failed', 'rolled_back', 'superseded', 'rejected', 'expired', 'aborted')),
    ADD CONSTRAINT ck_model_deployment_operation CHECK (operation IN ('deploy_model', 'rollback_model')),
    ADD CONSTRAINT ck_model_deployment_job_status CHECK (
        job_execution_status IS NULL OR job_execution_status IN (
            'QUEUED', 'IN_PROGRESS', 'SUCCEEDED', 'FAILED', 'REJECTED', 'TIMED_OUT', 'CANCELED', 'REMOVED'));
CREATE INDEX ix_model_deployment_rollout ON model_deployment (rollout_id);

ALTER TABLE node
    ADD COLUMN cert_not_after timestamptz,
    ADD COLUMN cert_notice_days smallint,
    ADD COLUMN agent_params_schema jsonb,
    ADD COLUMN vision_operational boolean,
    ADD CONSTRAINT ck_node_cert_notice CHECK (cert_notice_days IS NULL OR cert_notice_days IN (30, 7, 1));

-- Vista instantánea (SPEC-024): solo metadatos; ninguna columna guarda la imagen (INV-07).
CREATE TABLE snapshot_request (
    snapshot_request_id uuid NOT NULL,
    command_id uuid NOT NULL,
    space_id uuid NOT NULL,
    node_id uuid NOT NULL,
    requested_by uuid NOT NULL,
    purpose text NOT NULL,
    reason text NOT NULL,
    outcome text NOT NULL DEFAULT 'pending',
    bytes integer,
    width_px smallint,
    requested_at timestamptz NOT NULL DEFAULT now(),
    finished_at timestamptz,
    CONSTRAINT pk_snapshot_request PRIMARY KEY (snapshot_request_id),
    CONSTRAINT fk_snapshot_request_command FOREIGN KEY (command_id) REFERENCES command (command_id),
    CONSTRAINT fk_snapshot_request_space FOREIGN KEY (space_id) REFERENCES space (space_id),
    CONSTRAINT fk_snapshot_request_node FOREIGN KEY (node_id) REFERENCES node (node_id),
    CONSTRAINT fk_snapshot_request_user FOREIGN KEY (requested_by) REFERENCES app_user (app_user_id),
    CONSTRAINT ck_snapshot_request_purpose CHECK (purpose IN ('view', 'config')),
    CONSTRAINT ck_snapshot_request_reason CHECK (reason IN ('verify_occupancy', 'verify_incident', 'maintenance', 'zone_setup')),
    CONSTRAINT ck_snapshot_request_purpose_reason CHECK ((purpose = 'config') = (reason = 'zone_setup')),
    CONSTRAINT ck_snapshot_request_outcome CHECK (outcome IN ('pending', 'delivered', 'not_operational', 'timeout', 'censor_failed', 'error')),
    CONSTRAINT ck_snapshot_request_bytes CHECK (bytes IS NULL OR bytes BETWEEN 1 AND 102400),
    CONSTRAINT ck_snapshot_request_width CHECK (width_px IS NULL OR width_px BETWEEN 1 AND 320)
);
CREATE INDEX ix_snapshot_request_quota ON snapshot_request (requested_by, space_id, requested_at DESC);

-- drift_suspected lo emite el núcleo en la tabla de eventos de nodo, no el nodo.
ALTER TABLE node_event
    DROP CONSTRAINT ck_node_event_kind,
    ADD CONSTRAINT ck_node_event_kind CHECK (
        (message_type = 'event' AND kind IN ('node_started', 'sensor_fault', 'camera_fault', 'queue_high', 'storage_low',
                                             'temperature_high', 'throttling', 'time_unsynced', 'deploy_failed', 'threshold_crossed',
                                             'drift_suspected'))
        OR (message_type = 'ack' AND kind IN ('received', 'executing', 'succeeded', 'failed', 'expired')));
