-- Módulo operations · data-model §3.10: work_item (tablero de tres columnas con prioridad, D-24, DLT-019).
-- created_by es referencia lógica: lo crea un usuario o una tarea programada (FE-18), así que no lleva FK a app_user.

CREATE TABLE work_item (
    work_item_id uuid NOT NULL,
    space_id uuid NOT NULL,
    title text NOT NULL,
    description text NOT NULL,
    status text NOT NULL,
    priority text NOT NULL,
    assignee_id uuid,
    alert_id uuid,
    created_by uuid NOT NULL,
    due_on date,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    closed_at timestamptz,
    CONSTRAINT pk_work_item PRIMARY KEY (work_item_id),
    CONSTRAINT fk_work_item_space FOREIGN KEY (space_id) REFERENCES space (space_id),
    CONSTRAINT fk_work_item_assignee FOREIGN KEY (assignee_id) REFERENCES app_user (app_user_id),
    CONSTRAINT fk_work_item_alert FOREIGN KEY (space_id, alert_id) REFERENCES alert (space_id, alert_id),
    CONSTRAINT ck_work_item_status CHECK (status IN ('todo', 'in_progress', 'done')),
    CONSTRAINT ck_work_item_priority CHECK (priority IN ('low', 'medium', 'high'))
);
CREATE INDEX ix_work_item_board ON work_item (space_id, status, priority);
