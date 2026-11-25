-- Módulo devices · data-model §3.2: model_version, node, node_assignment, model_deployment, command, node_event, node_heartbeat.
-- Incluye los EXCLUDE de asignación (btree_gist), ck_node_thing_name (INV-06), ck_node_event_kind (CAMBIO-004), la partición mensual de
-- node_heartbeat (§5) y las purgas por lotes de node_event y command.

CREATE TABLE model_version (
    model_version_id uuid NOT NULL,
    name text NOT NULL,
    version text NOT NULL,
    artifact_key text NOT NULL,
    sha256 text NOT NULL,
    input_size smallint NOT NULL,
    status text NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT pk_model_version PRIMARY KEY (model_version_id),
    CONSTRAINT uq_model_version UNIQUE (name, version),
    CONSTRAINT ck_model_version_sha256 CHECK (sha256 ~ '^[0-9a-f]{64}$'),
    CONSTRAINT ck_model_version_status CHECK (status IN ('candidate', 'approved', 'retired'))
);

CREATE TABLE node (
    node_id uuid NOT NULL,
    thing_name text NOT NULL,
    hardware_model text NOT NULL,
    has_camera boolean NOT NULL,
    is_emulated boolean NOT NULL,
    status text NOT NULL,
    model_version_id uuid,
    agent_version text NOT NULL,
    config_version integer NOT NULL,
    last_seen_at timestamptz,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT pk_node PRIMARY KEY (node_id),
    CONSTRAINT uq_node_thing_name UNIQUE (thing_name),
    -- El Thing, el clientid y el segmento {node_id} del tópico y del Shadow son el mismo valor (INV-06, AUD-F0-21).
    CONSTRAINT ck_node_thing_name CHECK (thing_name = node_id::text),
    CONSTRAINT ck_node_status CHECK (status IN ('provisioned', 'active', 'maintenance', 'retired')),
    CONSTRAINT fk_node_model_version FOREIGN KEY (model_version_id) REFERENCES model_version (model_version_id)
);
CREATE INDEX ix_node_last_seen ON node (last_seen_at) WHERE status = 'active';

CREATE TABLE node_assignment (
    node_assignment_id uuid NOT NULL,
    node_id uuid NOT NULL,
    space_id uuid NOT NULL,
    valid tstzrange NOT NULL,
    location_lat numeric(9, 6),
    location_lon numeric(9, 6),
    created_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT pk_node_assignment PRIMARY KEY (node_assignment_id),
    CONSTRAINT fk_node_assignment_node FOREIGN KEY (node_id) REFERENCES node (node_id),
    CONSTRAINT fk_node_assignment_space FOREIGN KEY (space_id) REFERENCES space (space_id),
    CONSTRAINT ck_node_assignment_valid CHECK (NOT isempty(valid)),
    -- Ubicación del nodo (DLT-035): ambas coordenadas o ninguna, dentro del rango WGS84.
    CONSTRAINT ck_node_assignment_location_pair CHECK ((location_lat IS NULL) = (location_lon IS NULL)),
    CONSTRAINT ck_node_assignment_location_range CHECK (
        (location_lat IS NULL OR location_lat BETWEEN -90 AND 90) AND (location_lon IS NULL OR location_lon BETWEEN -180 AND 180)),
    -- Un nodo en un solo espacio y un espacio con un solo nodo en cada instante (03 D-04).
    CONSTRAINT ex_node_assignment_node EXCLUDE USING gist (node_id WITH =, valid WITH &&),
    CONSTRAINT ex_node_assignment_space EXCLUDE USING gist (space_id WITH =, valid WITH &&)
);
CREATE INDEX ix_node_assignment_open ON node_assignment (node_id) WHERE upper_inf(valid);

CREATE TABLE model_deployment (
    model_deployment_id uuid NOT NULL,
    model_version_id uuid NOT NULL,
    node_id uuid NOT NULL,
    status text NOT NULL,
    stage smallint NOT NULL,
    requested_at timestamptz NOT NULL DEFAULT now(),
    finished_at timestamptz,
    detail text,
    CONSTRAINT pk_model_deployment PRIMARY KEY (model_deployment_id),
    CONSTRAINT fk_model_deployment_model FOREIGN KEY (model_version_id) REFERENCES model_version (model_version_id),
    CONSTRAINT fk_model_deployment_node FOREIGN KEY (node_id) REFERENCES node (node_id),
    CONSTRAINT ck_model_deployment_status CHECK (status IN ('pending', 'deploying', 'active', 'failed', 'rolled_back', 'superseded'))
);
CREATE UNIQUE INDEX uq_model_deployment_active ON model_deployment (node_id) WHERE status = 'active';
CREATE INDEX ix_model_deployment_node ON model_deployment (node_id, requested_at DESC);

-- Órdenes a nodos (D-07, DLT-016). space_id admite nulo: nodo sin asignar, solo admin (data-model §6).
CREATE TABLE command (
    command_id uuid NOT NULL,
    node_id uuid NOT NULL,
    space_id uuid,
    kind text NOT NULL,
    class text NOT NULL,
    params jsonb NOT NULL,
    state text NOT NULL,
    attempts smallint NOT NULL DEFAULT 0,
    origin_kind text NOT NULL,
    origin_id uuid NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    expires_at timestamptz NOT NULL,
    sent_at timestamptz,
    finished_at timestamptz,
    result_code text,
    result_detail text,
    CONSTRAINT pk_command PRIMARY KEY (command_id),
    CONSTRAINT fk_command_node FOREIGN KEY (node_id) REFERENCES node (node_id),
    CONSTRAINT ck_command_class CHECK (class IN ('interactive', 'maintenance')),
    CONSTRAINT ck_command_state CHECK (state IN ('created', 'sent', 'received', 'executing', 'succeeded', 'failed', 'expired')),
    CONSTRAINT ck_command_attempts CHECK (attempts BETWEEN 0 AND 3),
    CONSTRAINT ck_command_origin CHECK (origin_kind IN ('user', 'task'))
);
CREATE INDEX ix_command_pending ON command (node_id, created_at) WHERE state IN ('created', 'sent', 'received', 'executing');
CREATE INDEX ix_command_expiry ON command (expires_at) WHERE state IN ('created', 'sent', 'received', 'executing');

-- Mensajes event y ack; la unicidad (node_id, msg_id) hace idempotente su procesamiento (INV-02).
CREATE TABLE node_event (
    node_event_id uuid NOT NULL,
    node_id uuid NOT NULL,
    msg_id uuid NOT NULL,
    message_type text NOT NULL,
    kind text NOT NULL,
    command_id uuid,
    payload jsonb NOT NULL,
    sent_at timestamptz NOT NULL,
    received_at timestamptz NOT NULL,
    ts_skewed boolean NOT NULL DEFAULT false,
    traceparent text,
    CONSTRAINT pk_node_event PRIMARY KEY (node_event_id),
    CONSTRAINT fk_node_event_node FOREIGN KEY (node_id) REFERENCES node (node_id),
    CONSTRAINT uq_node_event_node_msg UNIQUE (node_id, msg_id),
    CONSTRAINT ck_node_event_type CHECK (message_type IN ('event', 'ack')),
    CONSTRAINT ck_node_event_ack CHECK ((message_type = 'ack') = (command_id IS NOT NULL)),
    -- Vocabulario de code en event.v1 y de state en ack.v1 (CAMBIO-004, SPEC-006 R41).
    CONSTRAINT ck_node_event_kind CHECK (
        (message_type = 'event' AND kind IN ('node_started', 'sensor_fault', 'camera_fault', 'queue_high', 'storage_low',
                                             'temperature_high', 'throttling', 'time_unsynced', 'deploy_failed', 'threshold_crossed'))
        OR (message_type = 'ack' AND kind IN ('received', 'executing', 'succeeded', 'failed', 'expired')))
);
CREATE INDEX ix_node_event_node_ts ON node_event (node_id, received_at DESC);

CREATE TABLE node_heartbeat (
    node_id uuid NOT NULL,
    ts timestamptz NOT NULL,
    msg_id uuid NOT NULL,
    uptime_s integer NOT NULL,
    cpu_pct real NOT NULL,
    mem_pct real NOT NULL,
    disk_pct real NOT NULL,
    soc_temp_c real NOT NULL,
    throttled boolean NOT NULL,
    queue_depth integer NOT NULL,
    link_type text NOT NULL,
    rssi_dbm smallint,
    agent_version text NOT NULL,
    config_version integer NOT NULL,
    model_version text,
    inference_p95_ms real,
    valid_capture_ratio real,
    ingested_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT pk_node_heartbeat PRIMARY KEY (node_id, ts),
    CONSTRAINT fk_node_heartbeat_node FOREIGN KEY (node_id) REFERENCES node (node_id),
    CONSTRAINT ck_node_heartbeat_pct CHECK (cpu_pct BETWEEN 0 AND 100 AND mem_pct BETWEEN 0 AND 100 AND disk_pct BETWEEN 0 AND 100),
    CONSTRAINT ck_node_heartbeat_link CHECK (link_type IN ('wifi', 'ethernet', 'cellular'))
) PARTITION BY RANGE (ts);
CREATE INDEX brin_node_heartbeat_ts ON node_heartbeat USING brin (ts);

SELECT partman.create_parent(
    p_parent_table := 'public.node_heartbeat', p_control := 'ts', p_interval := '1 month', p_type := 'range',
    p_premake := 3, p_default_table := false, p_jobmon := false,
    p_start_partition := to_char(date_trunc('month', now() - interval '90 days'), 'YYYY-MM-DD HH24:MI:SS'));
UPDATE partman.part_config
   SET retention = '90 days', retention_keep_table = false, infinite_time_partitions = true
 WHERE parent_table = 'public.node_heartbeat';

-- Purgas por lotes de bajo volumen (data-model §5, DLT-025, SPEC-006 R39): node_event (90 días por received_at) y command (90 días, estado final).
CREATE PROCEDURE purge_node_event(p_batch integer DEFAULT 1000)
LANGUAGE plpgsql AS $$
DECLARE
    n integer;
BEGIN
    LOOP
        DELETE FROM node_event
         WHERE ctid IN (SELECT ctid FROM node_event WHERE received_at < now() - interval '90 days' LIMIT p_batch);
        GET DIAGNOSTICS n = ROW_COUNT;
        EXIT WHEN n = 0;
        COMMIT;
    END LOOP;
END
$$;

CREATE PROCEDURE purge_command(p_batch integer DEFAULT 1000)
LANGUAGE plpgsql AS $$
DECLARE
    n integer;
BEGIN
    LOOP
        DELETE FROM command
         WHERE ctid IN (SELECT ctid FROM command
                         WHERE state IN ('succeeded', 'failed', 'expired') AND created_at < now() - interval '90 days'
                         LIMIT p_batch);
        GET DIAGNOSTICS n = ROW_COUNT;
        EXIT WHEN n = 0;
        COMMIT;
    END LOOP;
END
$$;
SELECT spazia_schedule('spazia_purge_node_event', '11 * * * *', 'CALL public.purge_node_event()');
SELECT spazia_schedule('spazia_purge_command', '12 * * * *', 'CALL public.purge_command()');
