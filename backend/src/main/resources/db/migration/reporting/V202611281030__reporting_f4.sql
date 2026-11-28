-- Módulo reporting · F4 (SPEC-020 §2.3 y SPEC-021 §2.3, LOTE-F4-01): resumen narrado por reporte y parte diario de operación.
-- Migración aditiva sobre V1_11. Solo cifras verificadas llegan a status published (CHECK de unverified_count).

CREATE TABLE report_summary (
    report_summary_id uuid NOT NULL,
    report_id uuid NOT NULL,
    space_id uuid NOT NULL,
    content_hash text NOT NULL,
    status text NOT NULL,
    paragraphs jsonb NOT NULL,
    unverified_count smallint NOT NULL,
    model text NOT NULL,
    prompt_version text NOT NULL,
    cached boolean NOT NULL,
    cost_usd numeric(10, 6) NOT NULL DEFAULT 0,
    generated_by uuid NOT NULL,
    generated_at timestamptz NOT NULL DEFAULT now(),
    published_by uuid,
    published_at timestamptz,
    regenerations_today smallint NOT NULL DEFAULT 0,
    regenerations_day date NOT NULL,
    CONSTRAINT pk_report_summary PRIMARY KEY (report_summary_id),
    CONSTRAINT uq_report_summary_report UNIQUE (report_id),
    CONSTRAINT fk_report_summary_report FOREIGN KEY (report_id) REFERENCES report (report_id) ON DELETE CASCADE,
    CONSTRAINT fk_report_summary_space FOREIGN KEY (space_id) REFERENCES space (space_id),
    CONSTRAINT fk_report_summary_generated_by FOREIGN KEY (generated_by) REFERENCES app_user (app_user_id),
    CONSTRAINT fk_report_summary_published_by FOREIGN KEY (published_by) REFERENCES app_user (app_user_id),
    CONSTRAINT ck_report_summary_hash CHECK (content_hash ~ '^[0-9a-f]{64}$'),
    CONSTRAINT ck_report_summary_status CHECK (status IN ('draft', 'blocked', 'published')),
    CONSTRAINT ck_report_summary_unverified CHECK (unverified_count >= 0),
    CONSTRAINT ck_report_summary_published_clean CHECK (status <> 'published' OR unverified_count = 0),
    CONSTRAINT ck_report_summary_published_at CHECK ((status = 'published') = (published_at IS NOT NULL))
);
CREATE INDEX ix_report_summary_space ON report_summary (space_id);

-- Parte diario por espacio y fecha; purga a los 90 días [SUPUESTO] por la tarea de retención.
CREATE TABLE daily_ops_report (
    daily_ops_report_id uuid NOT NULL,
    space_id uuid NOT NULL,
    report_date date NOT NULL,
    status text NOT NULL,
    sections jsonb NOT NULL,
    content_hash text NOT NULL,
    narrative jsonb,
    narrative_status text NOT NULL,
    model text,
    prompt_version text,
    generated_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT pk_daily_ops_report PRIMARY KEY (daily_ops_report_id),
    CONSTRAINT uq_daily_ops_report_day UNIQUE (space_id, report_date),
    CONSTRAINT fk_daily_ops_report_space FOREIGN KEY (space_id) REFERENCES space (space_id),
    CONSTRAINT ck_daily_ops_report_status CHECK (status IN ('ready', 'partial')),
    CONSTRAINT ck_daily_ops_report_hash CHECK (content_hash ~ '^[0-9a-f]{64}$'),
    CONSTRAINT ck_daily_ops_report_narrative CHECK (
        narrative_status IN ('ok', 'ai_disabled', 'ai_unavailable', 'budget_exhausted', 'omitted'))
);
CREATE INDEX ix_daily_ops_report_date ON daily_ops_report (report_date);
