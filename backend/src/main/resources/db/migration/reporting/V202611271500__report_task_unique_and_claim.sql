-- Módulo reporting · revisión de seguridad de F3 (SR-03, SR-04; CP-14, F-05).

-- SR-03: un solo reporte por ejecución programada. origin_id = task_run_id cuando origin_kind = 'task'; la inserción idempotente del
-- servicio usa este índice (ON CONFLICT) para que dos réplicas no generen dos reportes ni dos avisos de la misma ventana.
CREATE UNIQUE INDEX uq_report_task_origin ON report (origin_id) WHERE origin_kind = 'task';

-- SR-04: instante en que una réplica reclamó el reporte; los reportes a pedido en curso más allá del plazo pasan a fallidos.
ALTER TABLE report ADD COLUMN claimed_at timestamptz;
