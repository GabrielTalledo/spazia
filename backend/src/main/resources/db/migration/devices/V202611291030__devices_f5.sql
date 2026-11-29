-- Módulo devices · F5 (SPEC-027 §2.3 y SPEC-030 §2.4, LOTE-F5-01): baja del nodo, modos de operación, certificados con
-- rotación por CSR (ADR-0028), despliegue del agente por etapas con umbral de aborto y resultado de los comandos de la
-- sesión de mantenimiento (ADR-0025). Migración aditiva. Las tablas de flota son de plataforma (sin space_id), como node.

-- Baja: las filas 'retired' previas reciben decommissioned_at = updated_at antes de la restricción.
ALTER TABLE node
    ADD COLUMN decommissioned_at timestamptz,
    ADD COLUMN decommission_reason text,
    ADD COLUMN mode text NOT NULL DEFAULT 'normal',
    ADD COLUMN mode_source text NOT NULL DEFAULT 'default',
    ADD COLUMN mode_changed_at timestamptz,
    ADD COLUMN fleet_group text NOT NULL DEFAULT 'general';
UPDATE node SET decommissioned_at = updated_at WHERE status = 'retired' AND decommissioned_at IS NULL;
ALTER TABLE node
    -- Unidireccional: el retiro previo a F5 no fija la fecha; la baja de F5 (decommissionNode) sí la llena.
    ADD CONSTRAINT ck_node_decommissioned CHECK (status = 'retired' OR decommissioned_at IS NULL),
    ADD CONSTRAINT ck_node_decommission_reason CHECK (decommission_reason IS NULL OR char_length(decommission_reason) <= 200),
    ADD CONSTRAINT ck_node_mode CHECK (mode IN ('normal', 'event', 'maintenance')),
    ADD CONSTRAINT ck_node_mode_source CHECK (mode_source IN ('default', 'space', 'node')),
    ADD CONSTRAINT ck_node_fleet_group CHECK (fleet_group IN ('canary', 'general'));
-- Consulta: etapa 1 del despliegue (grupo de prueba).
CREATE INDEX ix_node_fleet_group ON node (fleet_group) WHERE status <> 'retired';

-- Certificados del nodo; se guarda el identificador, nunca la clave (la clave privada no sale del nodo, RG-07).
-- node.cert_not_after y node.cert_notice_days se conservan (migración aditiva); la fuente pasa a ser esta tabla.
CREATE TABLE node_certificate (
    certificate_id text NOT NULL,
    node_id uuid NOT NULL,
    status text NOT NULL,
    not_before timestamptz NOT NULL,
    not_after timestamptz NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    activated_at timestamptz,
    revoked_at timestamptz,
    revoke_reason text,
    notice_days_sent smallint[] NOT NULL DEFAULT '{}',
    CONSTRAINT pk_node_certificate PRIMARY KEY (certificate_id),
    CONSTRAINT fk_node_certificate_node FOREIGN KEY (node_id) REFERENCES node (node_id),
    CONSTRAINT ck_node_certificate_id CHECK (certificate_id ~ '^[0-9a-f]{64}$'),
    CONSTRAINT ck_node_certificate_status CHECK (status IN ('pending', 'active', 'revoked')),
    CONSTRAINT ck_node_certificate_validity CHECK (not_after > not_before),
    CONSTRAINT ck_node_certificate_revoke_reason CHECK (
        revoke_reason IS NULL OR revoke_reason IN ('rotated', 'decommissioned', 'rotation_failed', 'compromised')),
    CONSTRAINT ck_node_certificate_revoked CHECK ((status = 'revoked') = (revoked_at IS NOT NULL AND revoke_reason IS NOT NULL))
);
CREATE UNIQUE INDEX uq_node_certificate_active ON node_certificate (node_id) WHERE status = 'active';
CREATE UNIQUE INDEX uq_node_certificate_pending ON node_certificate (node_id) WHERE status = 'pending';
-- Consulta: listFleetCertificates?expiring_within_days y la tarea cert_expiry.
CREATE INDEX ix_node_certificate_expiry ON node_certificate (not_after) WHERE status = 'active';

-- Relleno: último certificado del alta completada de cada nodo vigente con vencimiento conocido. Sin vencimiento no se
-- inventa una fecha: el nodo queda sin fila hasta la próxima sincronización.
INSERT INTO node_certificate (certificate_id, node_id, status, not_before, not_after, activated_at, notice_days_sent)
SELECT DISTINCT ON (o.node_id) o.certificate_id, o.node_id, 'active',
       LEAST(o.started_at, n.cert_not_after - interval '1 day'), n.cert_not_after, o.finished_at,
       CASE WHEN n.cert_notice_days IS NULL THEN '{}'::smallint[] ELSE ARRAY[n.cert_notice_days] END
  FROM node_onboarding o JOIN node n ON n.node_id = o.node_id
 WHERE o.status = 'completed' AND o.certificate_id IS NOT NULL AND n.cert_not_after IS NOT NULL AND n.status <> 'retired'
 ORDER BY o.node_id, o.finished_at DESC
ON CONFLICT (certificate_id) DO NOTHING;

CREATE TABLE certificate_rotation (
    rotation_id uuid NOT NULL,
    node_id uuid NOT NULL,
    old_certificate_id text NOT NULL,
    new_certificate_id text,
    job_id text,
    trigger text NOT NULL,
    status text NOT NULL,
    failure_code text,
    requested_by uuid,
    created_at timestamptz NOT NULL DEFAULT now(),
    finished_at timestamptz,
    CONSTRAINT pk_certificate_rotation PRIMARY KEY (rotation_id),
    CONSTRAINT fk_certificate_rotation_node FOREIGN KEY (node_id) REFERENCES node (node_id),
    CONSTRAINT fk_certificate_rotation_old FOREIGN KEY (old_certificate_id) REFERENCES node_certificate (certificate_id),
    CONSTRAINT fk_certificate_rotation_new FOREIGN KEY (new_certificate_id) REFERENCES node_certificate (certificate_id),
    CONSTRAINT fk_certificate_rotation_user FOREIGN KEY (requested_by) REFERENCES app_user (app_user_id),
    CONSTRAINT ck_certificate_rotation_trigger CHECK (trigger IN ('manual', 'scheduled')),
    CONSTRAINT ck_certificate_rotation_status CHECK (
        status IN ('requested', 'csr_received', 'issued', 'succeeded', 'failed', 'expired')),
    CONSTRAINT ck_certificate_rotation_finished CHECK ((status IN ('requested', 'csr_received', 'issued')) = (finished_at IS NULL)),
    CONSTRAINT ck_certificate_rotation_failure CHECK ((status = 'failed') = (failure_code IS NOT NULL))
);
-- Una rotación abierta por nodo (R5).
CREATE UNIQUE INDEX uq_certificate_rotation_open ON certificate_rotation (node_id) WHERE finished_at IS NULL;
CREATE INDEX ix_certificate_rotation_node ON certificate_rotation (node_id, created_at DESC);

-- Despliegue por etapas (R8, R9). awaiting_promotion es un estado abierto (sin finished_at).
ALTER TABLE agent_deployment
    ADD COLUMN abort_threshold_pct smallint NOT NULL DEFAULT 10,
    ADD COLUMN promotion text NOT NULL DEFAULT 'auto',
    ADD COLUMN current_stage smallint,
    ADD COLUMN abort_reason text;
UPDATE agent_deployment SET abort_reason = 'manual' WHERE state = 'aborted' AND abort_reason IS NULL;
ALTER TABLE agent_deployment
    DROP CONSTRAINT ck_agent_deployment_state,
    ADD CONSTRAINT ck_agent_deployment_state CHECK (
        state IN ('created', 'in_progress', 'awaiting_promotion', 'succeeded', 'aborted', 'failed')),
    DROP CONSTRAINT ck_agent_deployment_finished,
    ADD CONSTRAINT ck_agent_deployment_finished CHECK (
        (state IN ('created', 'in_progress', 'awaiting_promotion')) = (finished_at IS NULL)),
    ADD CONSTRAINT ck_agent_deployment_abort_threshold CHECK (abort_threshold_pct = 10),
    ADD CONSTRAINT ck_agent_deployment_promotion CHECK (promotion IN ('auto', 'manual')),
    ADD CONSTRAINT ck_agent_deployment_current_stage CHECK (current_stage IS NULL OR current_stage >= 1),
    ADD CONSTRAINT ck_agent_deployment_abort_reason CHECK (abort_reason IS NULL OR abort_reason IN ('failure_ratio', 'manual', 'timeout')),
    ADD CONSTRAINT ck_agent_deployment_aborted CHECK ((state = 'aborted') = (abort_reason IS NOT NULL));

-- Etapa 1 = grupo de prueba (canary); 2..n = resto. Una etapa solo inicia si la anterior terminó 'succeeded' (servicio).
CREATE TABLE agent_deployment_stage (
    agent_deployment_id uuid NOT NULL,
    stage smallint NOT NULL,
    job_id text,
    status text NOT NULL,
    total_count integer NOT NULL,
    failed_count integer NOT NULL DEFAULT 0,
    started_at timestamptz,
    finished_at timestamptz,
    CONSTRAINT pk_agent_deployment_stage PRIMARY KEY (agent_deployment_id, stage),
    CONSTRAINT uq_agent_deployment_stage_job UNIQUE (job_id),
    CONSTRAINT fk_agent_deployment_stage_deployment FOREIGN KEY (agent_deployment_id) REFERENCES agent_deployment (agent_deployment_id),
    CONSTRAINT ck_agent_deployment_stage_number CHECK (stage >= 1),
    CONSTRAINT ck_agent_deployment_stage_status CHECK (status IN ('pending', 'in_progress', 'succeeded', 'failed', 'aborted')),
    CONSTRAINT ck_agent_deployment_stage_total CHECK (total_count > 0),
    CONSTRAINT ck_agent_deployment_stage_failed CHECK (failed_count BETWEEN 0 AND total_count),
    CONSTRAINT ck_agent_deployment_stage_started CHECK (status = 'pending' OR started_at IS NOT NULL),
    CONSTRAINT ck_agent_deployment_stage_finished CHECK ((status IN ('pending', 'in_progress')) = (finished_at IS NULL))
);

-- Estados del nodo en el despliegue según D-07 (R12): 'deploying' pasa a 'executing'. 'deploying' se admite aún de forma
-- transitoria porque el sondeo de F4 lo escribe; el lote que implemente R12 lo retira con una migración posterior.
ALTER TABLE agent_deployment_node DROP CONSTRAINT ck_agent_deployment_node_status;
UPDATE agent_deployment_node SET status = 'executing' WHERE status = 'deploying';
ALTER TABLE agent_deployment_node
    ADD CONSTRAINT ck_agent_deployment_node_status CHECK (status IN (
        'pending', 'sent', 'executing', 'deploying', 'active', 'failed', 'rolled_back', 'superseded', 'rejected', 'expired', 'aborted'));

-- Perfiles de modo: intervalos de lectura y latido, captura y plantilla de pantalla (R15). capture nulo = sin captura.
CREATE TABLE node_mode_profile (
    mode text NOT NULL,
    reading_interval_s integer NOT NULL,
    heartbeat_interval_s integer NOT NULL,
    capture_interval_s integer,
    display_template text NOT NULL,
    updated_by uuid,
    updated_at timestamptz NOT NULL DEFAULT now(),
    version integer NOT NULL DEFAULT 0,
    CONSTRAINT pk_node_mode_profile PRIMARY KEY (mode),
    CONSTRAINT fk_node_mode_profile_user FOREIGN KEY (updated_by) REFERENCES app_user (app_user_id),
    CONSTRAINT ck_node_mode_profile_mode CHECK (mode IN ('normal', 'event', 'maintenance')),
    CONSTRAINT ck_node_mode_profile_reading CHECK (reading_interval_s BETWEEN 10 AND 3600),
    CONSTRAINT ck_node_mode_profile_heartbeat CHECK (heartbeat_interval_s BETWEEN 30 AND 600),
    CONSTRAINT ck_node_mode_profile_capture CHECK (capture_interval_s IS NULL OR capture_interval_s BETWEEN 10 AND 3600),
    CONSTRAINT ck_node_mode_profile_template CHECK (display_template IN ('standard', 'event', 'maintenance'))
);
-- Semilla [SUPUESTO de SPEC-027]: normal = 60 s y latido 60 s; evento = lecturas y captura más frecuentes; mantenimiento =
-- latido de 30 s y sin captura.
INSERT INTO node_mode_profile (mode, reading_interval_s, heartbeat_interval_s, capture_interval_s, display_template) VALUES
    ('normal', 60, 60, 60, 'standard'),
    ('event', 30, 60, 30, 'event'),
    ('maintenance', 300, 30, NULL, 'maintenance');

-- Comandos de la sesión de mantenimiento: sin FK entre módulos (la sesión vive en operations); se valida en la aplicación.
-- result guarda la salida estructurada del diagnóstico, nunca texto libre de consola (ADR-0025).
ALTER TABLE command
    ADD COLUMN maintenance_session_id uuid,
    ADD COLUMN result jsonb,
    ADD CONSTRAINT ck_command_result CHECK (result IS NULL OR (jsonb_typeof(result) = 'object' AND octet_length(result::text) <= 8192));
-- Consulta: comandos de una sesión (MaintenanceCommands.list).
CREATE INDEX ix_command_maintenance_session ON command (maintenance_session_id, created_at) WHERE maintenance_session_id IS NOT NULL;

-- Eventos nuevos del nodo (event.v1): certificate_rotated autoriza revocar el anterior; mode_changed confirma el modo.
ALTER TABLE node_event
    DROP CONSTRAINT ck_node_event_kind,
    ADD CONSTRAINT ck_node_event_kind CHECK (
        (message_type = 'event' AND kind IN ('node_started', 'sensor_fault', 'camera_fault', 'queue_high', 'storage_low',
                                             'temperature_high', 'throttling', 'time_unsynced', 'deploy_failed', 'threshold_crossed',
                                             'drift_suspected', 'certificate_rotated', 'mode_changed'))
        OR (message_type = 'ack' AND kind IN ('received', 'executing', 'succeeded', 'failed', 'expired')));
