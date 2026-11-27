-- Módulo operations · F3 (FE-97, RNF-08, CP-30, DLT-008, DLT-041; ADR-0017; SPEC-002 adenda 1.6.0). Ensayo de restauración a una
-- instancia nueva. Un ensayo «passed» exige RTO <= 30 min y RPO <= 5 min medidos (RNF-08): la base rechaza el aprobado sin cifras o
-- fuera de meta. Quién lo registró queda en audit_log. Se conserva (es evidencia de la tesis, EV-###).
CREATE TABLE backup_drill (
    backup_drill_id uuid NOT NULL,
    source_kind text NOT NULL,
    restore_point timestamptz,
    started_at timestamptz NOT NULL,
    finished_at timestamptz,
    rto_seconds integer,
    rpo_seconds integer,
    outcome text NOT NULL DEFAULT 'running',
    target_label text NOT NULL,
    evidence_ref text,
    notes text,
    created_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT pk_backup_drill PRIMARY KEY (backup_drill_id),
    CONSTRAINT ck_backup_drill_source CHECK (source_kind IN ('pitr', 'logical_dump', 'snapshot')),
    CONSTRAINT ck_backup_drill_outcome CHECK (outcome IN ('running', 'passed', 'failed')),
    CONSTRAINT ck_backup_drill_finished CHECK ((outcome = 'running') = (finished_at IS NULL)),
    CONSTRAINT ck_backup_drill_times CHECK (finished_at IS NULL OR finished_at >= started_at),
    CONSTRAINT ck_backup_drill_measures CHECK ((rto_seconds IS NULL OR rto_seconds >= 0) AND (rpo_seconds IS NULL OR rpo_seconds >= 0)),
    CONSTRAINT ck_backup_drill_passed CHECK (
        outcome <> 'passed' OR (rto_seconds IS NOT NULL AND rpo_seconds IS NOT NULL AND rto_seconds <= 1800 AND rpo_seconds <= 300)),
    CONSTRAINT ck_backup_drill_target CHECK (char_length(target_label) BETWEEN 1 AND 120),
    CONSTRAINT ck_backup_drill_evidence CHECK (evidence_ref IS NULL OR evidence_ref ~ '^EV-[0-9]{3}$'),
    CONSTRAINT ck_backup_drill_notes CHECK (notes IS NULL OR char_length(notes) <= 2000)
);
CREATE INDEX ix_backup_drill_started ON backup_drill (started_at DESC);
