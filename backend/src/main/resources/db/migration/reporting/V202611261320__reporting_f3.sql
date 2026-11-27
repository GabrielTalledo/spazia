-- Módulo reporting · F3 (FE-73, FE-86, FE-48, F-05, SD-09, RF-16; SPEC-002 adenda 1.6.0, ADR-0015).

-- Reportes: secciones elegibles (FE-73), formato Excel (ADR-0015) y reporte diario (SD-09). Las secciones agrupan el catálogo IND:
-- summary (resumen y metas), environment (IND-01 a 05), occupancy (IND-06 a 12), booking (IND-13 a 18), alerts (IND-19 a 21) y
-- data_quality (IND-22 a 26). Sin elegir, el reporte lleva todas.
ALTER TABLE report
    ADD COLUMN sections text[] NOT NULL
        DEFAULT ARRAY['summary', 'environment', 'occupancy', 'booking', 'alerts', 'data_quality']::text[],
    DROP CONSTRAINT ck_report_kind,
    ADD CONSTRAINT ck_report_kind CHECK (kind IN ('daily', 'weekly', 'monthly', 'custom', 'bulletin')),
    DROP CONSTRAINT ck_report_format,
    ADD CONSTRAINT ck_report_format CHECK (format IN ('pdf', 'csv', 'xlsx')),
    ADD CONSTRAINT ck_report_sections CHECK (
        cardinality(sections) BETWEEN 1 AND 6
        AND sections <@ ARRAY['summary', 'environment', 'occupancy', 'booking', 'alerts', 'data_quality']::text[]);

-- Metas por indicador con semáforo (FE-86). Con higher_is_better: verde si valor >= warn_value, ámbar si alert_value < valor <
-- warn_value, rojo si valor <= alert_value; con lower_is_better, simétrico. Sin valor (dato ausente) no hay color (INV-03).
-- Quién la cambió queda en audit_log, no en la fila (03 §8).
CREATE TABLE indicator_goal (
    space_id uuid NOT NULL,
    indicator_code text NOT NULL,
    direction text NOT NULL,
    warn_value double precision NOT NULL,
    alert_value double precision NOT NULL,
    updated_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT pk_indicator_goal PRIMARY KEY (space_id, indicator_code),
    CONSTRAINT fk_indicator_goal_space FOREIGN KEY (space_id) REFERENCES space (space_id),
    CONSTRAINT ck_indicator_goal_code CHECK (indicator_code ~ '^IND-[0-9]{2}$'),
    CONSTRAINT ck_indicator_goal_direction CHECK (direction IN ('higher_is_better', 'lower_is_better')),
    CONSTRAINT ck_indicator_goal_order CHECK (
        (direction = 'higher_is_better' AND alert_value <= warn_value)
        OR (direction = 'lower_is_better' AND alert_value >= warn_value))
);
