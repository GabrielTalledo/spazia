-- Módulo devices · LOTE-F5-04 (SPEC-027 §2.3, DPR-082): baja en ambos sentidos, motivo de baja de hasta 300 caracteres
-- (contrato NodeDecommission), estado 'deploying' retirado (R12) y perfiles de modo con versión desde 1 (NodeModeProfile).
-- Migración aditiva: solo endurece restricciones después de normalizar los datos que las violarían.

-- DPR-082: todo nodo retirado tiene fecha de baja y ningún nodo vigente la tiene.
UPDATE node SET decommissioned_at = coalesce(updated_at, now()) WHERE status = 'retired' AND decommissioned_at IS NULL;
UPDATE node SET decommissioned_at = NULL, decommission_reason = NULL WHERE status <> 'retired' AND decommissioned_at IS NOT NULL;
ALTER TABLE node
    DROP CONSTRAINT ck_node_decommissioned,
    ADD CONSTRAINT ck_node_decommissioned CHECK ((status = 'retired') = (decommissioned_at IS NOT NULL)),
    DROP CONSTRAINT ck_node_decommission_reason,
    ADD CONSTRAINT ck_node_decommission_reason CHECK (decommission_reason IS NULL OR char_length(decommission_reason) <= 300);

-- R12: el sondeo ya escribe 'executing'; 'deploying' deja de admitirse.
UPDATE agent_deployment_node SET status = 'executing' WHERE status = 'deploying';
ALTER TABLE agent_deployment_node
    DROP CONSTRAINT ck_agent_deployment_node_status,
    ADD CONSTRAINT ck_agent_deployment_node_status CHECK (status IN (
        'pending', 'sent', 'executing', 'active', 'failed', 'rolled_back', 'superseded', 'rejected', 'expired', 'aborted'));

-- NodeModeProfile.version es ≥ 1 y expected_version ≥ 1: la versión inicial pasa a 1. Las semillas aún sin editar
-- (versión 0) toman los valores de SPEC-027 §2.1 [SUPUESTO]: normal 60/60/300, event 30/60/60, maintenance 300/120/null.
UPDATE node_mode_profile SET capture_interval_s = 300 WHERE mode = 'normal' AND version = 0 AND updated_by IS NULL;
UPDATE node_mode_profile SET capture_interval_s = 60 WHERE mode = 'event' AND version = 0 AND updated_by IS NULL;
UPDATE node_mode_profile SET heartbeat_interval_s = 120 WHERE mode = 'maintenance' AND version = 0 AND updated_by IS NULL;
UPDATE node_mode_profile SET version = version + 1 WHERE version = 0;
ALTER TABLE node_mode_profile
    ALTER COLUMN version SET DEFAULT 1,
    ADD CONSTRAINT ck_node_mode_profile_version CHECK (version >= 1);

-- Consulta: modo de espacio (R16) y salud por espacio leen los nodos vigentes por su asignación; node_assignment ya
-- tiene índice por nodo y espacio, así que no se agregan índices nuevos.
