-- Módulo devices · F4 (SPEC-023 R18, FE-57): actualización del agente por etapas. Son tablas de flota (como agent_release), sin space_id.

CREATE TABLE agent_deployment (
    agent_deployment_id uuid NOT NULL,
    agent_release_id uuid NOT NULL,
    state text NOT NULL DEFAULT 'created',
    requested_by uuid NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    finished_at timestamptz,
    CONSTRAINT pk_agent_deployment PRIMARY KEY (agent_deployment_id),
    CONSTRAINT fk_agent_deployment_release FOREIGN KEY (agent_release_id) REFERENCES agent_release (agent_release_id),
    CONSTRAINT fk_agent_deployment_user FOREIGN KEY (requested_by) REFERENCES app_user (app_user_id),
    CONSTRAINT ck_agent_deployment_state CHECK (state IN ('created', 'in_progress', 'succeeded', 'aborted', 'failed')),
    CONSTRAINT ck_agent_deployment_finished CHECK ((state IN ('created', 'in_progress')) = (finished_at IS NULL))
);
-- Sondeo de Jobs y comprobación de nodo ocupado: solo recorren los despliegues abiertos.
CREATE INDEX ix_agent_deployment_open ON agent_deployment (created_at) WHERE finished_at IS NULL;

CREATE TABLE agent_deployment_node (
    agent_deployment_id uuid NOT NULL,
    node_id uuid NOT NULL,
    stage smallint NOT NULL,
    job_id text,
    status text NOT NULL DEFAULT 'pending',
    result_code text,
    finished_at timestamptz,
    CONSTRAINT pk_agent_deployment_node PRIMARY KEY (agent_deployment_id, node_id),
    CONSTRAINT fk_agent_deployment_node_deployment FOREIGN KEY (agent_deployment_id) REFERENCES agent_deployment (agent_deployment_id),
    CONSTRAINT fk_agent_deployment_node_node FOREIGN KEY (node_id) REFERENCES node (node_id),
    CONSTRAINT ck_agent_deployment_node_stage CHECK (stage >= 1),
    CONSTRAINT ck_agent_deployment_node_status CHECK (status IN (
        'pending', 'deploying', 'active', 'failed', 'rolled_back', 'superseded', 'rejected', 'expired', 'aborted'))
);
