-- Módulo operations · F4 (SPEC-024 §2.1 E, LOTE-F4-01): plan de mantenimiento, origen de tareas en work_item y respaldo lógico.
-- maintenance_plan_item.space_id nulo = plan general de admin (se añade a la lista cerrada de data-model.md).

CREATE TABLE maintenance_plan_item (
    plan_item_id uuid NOT NULL,
    space_id uuid,
    title text NOT NULL,
    description text,
    asset text,
    every_days smallint NOT NULL,
    next_due date NOT NULL,
    active boolean NOT NULL DEFAULT true,
    created_by uuid NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT pk_maintenance_plan_item PRIMARY KEY (plan_item_id),
    CONSTRAINT fk_maintenance_plan_item_space FOREIGN KEY (space_id) REFERENCES space (space_id),
    CONSTRAINT fk_maintenance_plan_item_user FOREIGN KEY (created_by) REFERENCES app_user (app_user_id),
    CONSTRAINT ck_maintenance_plan_item_every CHECK (every_days BETWEEN 1 AND 366),
    CONSTRAINT ck_maintenance_plan_item_title CHECK (char_length(title) BETWEEN 1 AND 120)
);
CREATE INDEX ix_maintenance_plan_item_due ON maintenance_plan_item (next_due) WHERE active;
CREATE INDEX ix_maintenance_plan_item_space ON maintenance_plan_item (space_id) WHERE space_id IS NOT NULL;

-- source_task: tarea de origen (R15); idempotencia por (task_run_id, plan_item_id).
ALTER TABLE work_item
    ADD COLUMN plan_item_id uuid,
    ADD COLUMN task_run_id uuid,
    ADD COLUMN source_task text,
    ADD CONSTRAINT fk_work_item_plan_item FOREIGN KEY (plan_item_id) REFERENCES maintenance_plan_item (plan_item_id),
    ADD CONSTRAINT ck_work_item_source_task CHECK (source_task IS NULL OR source_task IN ('maintenance_plan'));
CREATE UNIQUE INDEX uq_work_item_plan_run ON work_item (task_run_id, plan_item_id) WHERE plan_item_id IS NOT NULL;

CREATE TABLE logical_dump (
    logical_dump_id uuid NOT NULL,
    task_run_id uuid NOT NULL,
    object_key text NOT NULL,
    prefix text NOT NULL,
    size_bytes bigint NOT NULL,
    sha256 text NOT NULL,
    started_at timestamptz NOT NULL,
    finished_at timestamptz NOT NULL,
    CONSTRAINT pk_logical_dump PRIMARY KEY (logical_dump_id),
    CONSTRAINT uq_logical_dump_key UNIQUE (object_key),
    CONSTRAINT ck_logical_dump_prefix CHECK (prefix IN ('daily', 'weekly')),
    CONSTRAINT ck_logical_dump_sha256 CHECK (sha256 ~ '^[0-9a-f]{64}$'),
    CONSTRAINT ck_logical_dump_size CHECK (size_bytes > 0)
);
