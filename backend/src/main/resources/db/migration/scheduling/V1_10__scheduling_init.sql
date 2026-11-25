-- Módulo scheduling · data-model §3.8: scheduled_task, task_run y la purga de ejecuciones (§5).
-- scheduled_task.space_id admite nulo solo en las tareas globales (ck_scheduled_task_scope, data-model §6).

CREATE TABLE scheduled_task (
    scheduled_task_id uuid NOT NULL,
    scope text NOT NULL,
    space_id uuid,
    kind text NOT NULL,
    cron_expr text NOT NULL,
    timezone text NOT NULL,
    params jsonb NOT NULL,
    enabled boolean NOT NULL,
    next_run_at timestamptz NOT NULL,
    last_run_at timestamptz,
    created_by uuid NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT pk_scheduled_task PRIMARY KEY (scheduled_task_id),
    CONSTRAINT fk_scheduled_task_space FOREIGN KEY (space_id) REFERENCES space (space_id),
    CONSTRAINT fk_scheduled_task_user FOREIGN KEY (created_by) REFERENCES app_user (app_user_id),
    CONSTRAINT ck_scheduled_task_scope CHECK (scope IN ('space', 'global') AND ((scope = 'space') = (space_id IS NOT NULL))),
    CONSTRAINT ck_scheduled_task_kind CHECK (kind IN ('report', 'bulletin', 'notice', 'command', 'maintenance_plan', 'purge', 'dump', 'recalc', 'cert_expiry'))
);
CREATE INDEX ix_scheduled_task_due ON scheduled_task (next_run_at) WHERE enabled;

CREATE TABLE task_run (
    task_run_id uuid NOT NULL,
    scheduled_task_id uuid NOT NULL,
    scheduled_for timestamptz NOT NULL,
    status text NOT NULL,
    attempt smallint NOT NULL,
    started_at timestamptz NOT NULL,
    finished_at timestamptz,
    error text,
    CONSTRAINT pk_task_run PRIMARY KEY (task_run_id),
    CONSTRAINT fk_task_run_task FOREIGN KEY (scheduled_task_id) REFERENCES scheduled_task (scheduled_task_id),
    CONSTRAINT uq_task_run_window UNIQUE (scheduled_task_id, scheduled_for),
    CONSTRAINT ck_task_run_status CHECK (status IN ('running', 'succeeded', 'failed', 'skipped')),
    CONSTRAINT ck_task_run_attempt CHECK (attempt BETWEEN 1 AND 4)
);

-- Purga por lotes: ejecuciones terminadas con más de 90 días (data-model §5 [SUPUESTO]).
CREATE PROCEDURE purge_task_run(p_batch integer DEFAULT 1000)
LANGUAGE plpgsql AS $$
DECLARE
    n integer;
BEGIN
    LOOP
        DELETE FROM task_run
         WHERE ctid IN (SELECT ctid FROM task_run
                         WHERE status <> 'running' AND started_at < now() - interval '90 days'
                         LIMIT p_batch);
        GET DIAGNOSTICS n = ROW_COUNT;
        EXIT WHEN n = 0;
        COMMIT;
    END LOOP;
END
$$;
SELECT spazia_schedule('spazia_purge_task_run', '15 * * * *', 'CALL public.purge_task_run()');
