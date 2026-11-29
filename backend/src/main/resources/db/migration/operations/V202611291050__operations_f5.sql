-- Módulo operations · F5 (SPEC-029 §2.3 y SPEC-030 §2.4, LOTE-F5-01; DPR-075): tablero de tareas con comentarios, historial y
-- lista de verificación; incidencias reportadas; activos del espacio y sesión de mantenimiento acotada por comandos
-- (ADR-0025, sin consola ni túnel). Migración aditiva. Las FK compuestas (space_id, …) garantizan en la base que una tarea
-- solo enlaza incidencias y activos de su mismo espacio (D-11).

-- Sin columna de archivo ni de imagen: la incidencia es solo texto (SPEC-029).
CREATE TABLE incident (
    incident_id uuid NOT NULL,
    space_id uuid NOT NULL,
    reporter_id uuid NOT NULL,
    category text NOT NULL,
    description text NOT NULL,
    status text NOT NULL DEFAULT 'open',
    resolution_note text,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    closed_at timestamptz,
    CONSTRAINT pk_incident PRIMARY KEY (incident_id),
    CONSTRAINT uq_incident_space_id UNIQUE (space_id, incident_id),
    CONSTRAINT fk_incident_space FOREIGN KEY (space_id) REFERENCES space (space_id),
    CONSTRAINT fk_incident_reporter FOREIGN KEY (reporter_id) REFERENCES app_user (app_user_id),
    CONSTRAINT ck_incident_category CHECK (category IN ('infrastructure', 'equipment', 'cleanliness', 'safety', 'other')),
    CONSTRAINT ck_incident_description CHECK (char_length(description) BETWEEN 10 AND 1000),
    CONSTRAINT ck_incident_status CHECK (status IN ('open', 'in_progress', 'resolved', 'dismissed')),
    CONSTRAINT ck_incident_resolution_note CHECK (resolution_note IS NULL OR char_length(resolution_note) <= 500),
    CONSTRAINT ck_incident_closed CHECK ((status IN ('resolved', 'dismissed')) = (closed_at IS NOT NULL))
);
-- Consulta: listSpaceIncidents (espacio y estado, recientes primero) y listMyIncidents (las de la persona).
CREATE INDEX ix_incident_space ON incident (space_id, status, created_at DESC);
CREATE INDEX ix_incident_reporter ON incident (reporter_id, created_at DESC);

CREATE TABLE asset (
    asset_id uuid NOT NULL,
    space_id uuid NOT NULL,
    name text NOT NULL,
    kind text NOT NULL,
    serial text,
    installed_on date,
    location_note text,
    status text NOT NULL DEFAULT 'active',
    created_by uuid NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT pk_asset PRIMARY KEY (asset_id),
    CONSTRAINT uq_asset_space_id UNIQUE (space_id, asset_id),
    CONSTRAINT fk_asset_space FOREIGN KEY (space_id) REFERENCES space (space_id),
    CONSTRAINT fk_asset_user FOREIGN KEY (created_by) REFERENCES app_user (app_user_id),
    CONSTRAINT ck_asset_name CHECK (char_length(name) BETWEEN 1 AND 120),
    CONSTRAINT ck_asset_kind CHECK (
        kind IN ('furniture', 'lighting', 'sports_equipment', 'water', 'vegetation', 'signage', 'node', 'other')),
    CONSTRAINT ck_asset_serial CHECK (serial IS NULL OR char_length(serial) <= 80),
    CONSTRAINT ck_asset_location_note CHECK (location_note IS NULL OR char_length(location_note) <= 200),
    CONSTRAINT ck_asset_status CHECK (status IN ('active', 'out_of_service', 'retired'))
);
-- Nombre único por espacio sin distinguir mayúsculas; también sirve a listSpaceAssets.
CREATE UNIQUE INDEX uq_asset_space_name ON asset (space_id, lower(name));

-- Tareas: enlaces a incidencia y activo, recordatorio y escalamiento (FE-24). Las tareas 'done' de F4 sin closed_at se
-- completan con updated_at antes de la restricción.
UPDATE work_item SET closed_at = updated_at WHERE status = 'done' AND closed_at IS NULL;
UPDATE work_item SET closed_at = NULL WHERE status <> 'done' AND closed_at IS NOT NULL;
ALTER TABLE work_item
    ADD COLUMN incident_id uuid,
    ADD COLUMN asset_id uuid,
    ADD COLUMN reminded_at timestamptz,
    ADD COLUMN escalated_at timestamptz,
    ADD CONSTRAINT fk_work_item_incident FOREIGN KEY (space_id, incident_id) REFERENCES incident (space_id, incident_id),
    ADD CONSTRAINT fk_work_item_asset FOREIGN KEY (space_id, asset_id) REFERENCES asset (space_id, asset_id),
    ADD CONSTRAINT ck_work_item_closed CHECK ((status = 'done') = (closed_at IS NOT NULL));
-- Una tarea abierta por alerta y por incidencia (409 en createWorkItemFromAlert y createWorkItemFromIncident).
CREATE UNIQUE INDEX uq_work_item_open_alert ON work_item (alert_id) WHERE alert_id IS NOT NULL AND status <> 'done';
CREATE UNIQUE INDEX uq_work_item_open_incident ON work_item (incident_id) WHERE incident_id IS NOT NULL AND status <> 'done';
-- Consulta: la tarea work_item_escalation busca vencidas abiertas; la ficha del activo lista sus tareas.
CREATE INDEX ix_work_item_overdue ON work_item (due_on) WHERE status <> 'done' AND due_on IS NOT NULL;
CREATE INDEX ix_work_item_asset ON work_item (asset_id) WHERE asset_id IS NOT NULL;

CREATE TABLE work_item_comment (
    comment_id uuid NOT NULL,
    work_item_id uuid NOT NULL,
    author_id uuid NOT NULL,
    body text NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT pk_work_item_comment PRIMARY KEY (comment_id),
    CONSTRAINT fk_work_item_comment_item FOREIGN KEY (work_item_id) REFERENCES work_item (work_item_id) ON DELETE CASCADE,
    CONSTRAINT fk_work_item_comment_author FOREIGN KEY (author_id) REFERENCES app_user (app_user_id),
    CONSTRAINT ck_work_item_comment_body CHECK (char_length(body) BETWEEN 1 AND 1000)
);
CREATE INDEX ix_work_item_comment_item ON work_item_comment (work_item_id, created_at);

-- Historial visible al operador; actor nulo = la plataforma (plan, escalamiento). audit_log conserva la traza de seguridad.
CREATE TABLE work_item_event (
    event_id uuid NOT NULL,
    work_item_id uuid NOT NULL,
    kind text NOT NULL,
    actor_id uuid,
    from_value text,
    to_value text,
    created_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT pk_work_item_event PRIMARY KEY (event_id),
    CONSTRAINT fk_work_item_event_item FOREIGN KEY (work_item_id) REFERENCES work_item (work_item_id) ON DELETE CASCADE,
    CONSTRAINT fk_work_item_event_actor FOREIGN KEY (actor_id) REFERENCES app_user (app_user_id),
    CONSTRAINT ck_work_item_event_kind CHECK (kind IN ('created', 'status_changed', 'assignee_changed', 'priority_changed',
        'due_changed', 'title_changed', 'reminder_sent', 'escalated', 'linked_alert', 'linked_incident')),
    CONSTRAINT ck_work_item_event_from CHECK (from_value IS NULL OR char_length(from_value) <= 120),
    CONSTRAINT ck_work_item_event_to CHECK (to_value IS NULL OR char_length(to_value) <= 120)
);
CREATE INDEX ix_work_item_event_item ON work_item_event (work_item_id, created_at);

CREATE TABLE work_item_check (
    check_id uuid NOT NULL,
    work_item_id uuid NOT NULL,
    label text NOT NULL,
    position smallint NOT NULL,
    done boolean NOT NULL DEFAULT false,
    done_by uuid,
    done_at timestamptz,
    CONSTRAINT pk_work_item_check PRIMARY KEY (check_id),
    CONSTRAINT uq_work_item_check_position UNIQUE (work_item_id, position),
    CONSTRAINT fk_work_item_check_item FOREIGN KEY (work_item_id) REFERENCES work_item (work_item_id) ON DELETE CASCADE,
    CONSTRAINT fk_work_item_check_done_by FOREIGN KEY (done_by) REFERENCES app_user (app_user_id),
    CONSTRAINT ck_work_item_check_label CHECK (char_length(label) BETWEEN 1 AND 120),
    CONSTRAINT ck_work_item_check_position CHECK (position BETWEEN 0 AND 29),
    CONSTRAINT ck_work_item_check_done CHECK (done = (done_at IS NOT NULL))
);

-- Plan preventivo: prioridad y lista de verificación que se copian a la tarea generada (rótulos de 120 o menos en la aplicación).
ALTER TABLE maintenance_plan_item
    ADD COLUMN priority text NOT NULL DEFAULT 'medium',
    ADD COLUMN checklist jsonb NOT NULL DEFAULT '[]',
    ADD CONSTRAINT ck_maintenance_plan_item_priority CHECK (priority IN ('low', 'medium', 'high')),
    ADD CONSTRAINT ck_maintenance_plan_item_checklist CHECK (jsonb_typeof(checklist) = 'array' AND jsonb_array_length(checklist) <= 30);

-- Sesión de mantenimiento (ADR-0025, DLT-019): a lo sumo 30 min [SUPUESTO] y 30 comandos; una abierta por nodo.
CREATE TABLE maintenance_session (
    session_id uuid NOT NULL,
    node_id uuid NOT NULL,
    space_id uuid NOT NULL,
    opened_by uuid NOT NULL,
    reason text NOT NULL,
    opened_at timestamptz NOT NULL DEFAULT now(),
    expires_at timestamptz NOT NULL,
    state text NOT NULL DEFAULT 'open',
    closed_at timestamptz,
    closed_by uuid,
    commands_used smallint NOT NULL DEFAULT 0,
    CONSTRAINT pk_maintenance_session PRIMARY KEY (session_id),
    CONSTRAINT fk_maintenance_session_node FOREIGN KEY (node_id) REFERENCES node (node_id),
    CONSTRAINT fk_maintenance_session_space FOREIGN KEY (space_id) REFERENCES space (space_id),
    CONSTRAINT fk_maintenance_session_opened_by FOREIGN KEY (opened_by) REFERENCES app_user (app_user_id),
    CONSTRAINT fk_maintenance_session_closed_by FOREIGN KEY (closed_by) REFERENCES app_user (app_user_id),
    CONSTRAINT ck_maintenance_session_reason CHECK (char_length(reason) BETWEEN 10 AND 200),
    CONSTRAINT ck_maintenance_session_expiry CHECK (expires_at > opened_at AND expires_at <= opened_at + interval '30 minutes'),
    CONSTRAINT ck_maintenance_session_state CHECK (state IN ('open', 'closed', 'expired')),
    CONSTRAINT ck_maintenance_session_closed CHECK ((state = 'open') = (closed_at IS NULL)),
    CONSTRAINT ck_maintenance_session_commands CHECK (commands_used BETWEEN 0 AND 30)
);
CREATE UNIQUE INDEX uq_maintenance_session_open ON maintenance_session (node_id) WHERE state = 'open';
CREATE INDEX ix_maintenance_session_node ON maintenance_session (node_id, opened_at DESC);
