-- Módulo devices · estado de enlace del nodo y retención de 30 días de latidos y eventos (LOTE-F1-06, SPEC-006 R26, R28 y R48, INV-02).
-- Migración aditiva (ADR-0002): link_state es nulo hasta el primer mensaje del nodo y solo lo cambian el barrido de silencio y el
-- primer mensaje posterior, de modo que cada transición se emite una sola vez. La presencia no lo modifica (indicio, 03 D-05 L576).
ALTER TABLE node
    ADD COLUMN link_state text,
    ADD CONSTRAINT ck_node_link_state CHECK (link_state IN ('online', 'offline'));

-- Retención de la telemetría del nodo: 30 días (FE-101, R28). partman conserva 90 días de particiones (prueba r38); las filas
-- de más de 30 días se borran por lotes con purge_node_heartbeat (DLT-025), aunque su partición siga viva.
CREATE OR REPLACE PROCEDURE purge_node_event(p_batch integer DEFAULT 1000)
LANGUAGE plpgsql AS $$
DECLARE
    n integer;
BEGIN
    LOOP
        DELETE FROM node_event
         WHERE ctid IN (SELECT ctid FROM node_event WHERE received_at < now() - interval '30 days' LIMIT p_batch);
        GET DIAGNOSTICS n = ROW_COUNT;
        EXIT WHEN n = 0;
        COMMIT;
    END LOOP;
END
$$;

-- La clave (node_id, ts) identifica la fila en la tabla particionada; ctid solo es único dentro de una partición.
CREATE PROCEDURE purge_node_heartbeat(p_batch integer DEFAULT 1000)
LANGUAGE plpgsql AS $$
DECLARE
    n integer;
BEGIN
    LOOP
        DELETE FROM node_heartbeat
         WHERE (node_id, ts) IN (SELECT node_id, ts FROM node_heartbeat WHERE ts < now() - interval '30 days' LIMIT p_batch);
        GET DIAGNOSTICS n = ROW_COUNT;
        EXIT WHEN n = 0;
        COMMIT;
    END LOOP;
END
$$;

-- El auxiliar spazia_schedule ya no existe (V1_15): se agenda con la misma guarda, solo si pg_cron está instalado.
DO $$
BEGIN
    IF to_regnamespace('cron') IS NOT NULL THEN
        PERFORM cron.schedule('spazia_purge_node_heartbeat', '13 * * * *', 'CALL public.purge_node_heartbeat()');
    END IF;
END
$$;
