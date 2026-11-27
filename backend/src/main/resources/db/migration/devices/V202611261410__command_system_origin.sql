-- Módulo devices · LOTE-F3-05 (FE-100, F-02, DLT-019). Orden de sistema: la alarma local que dispara una alerta (aviso al abrirla y
-- clear_display al cerrarla) no la emite una persona ni una tarea. origin_id guarda el alert_id del episodio.
-- Aditiva: amplía la lista cerrada del CHECK sin tocar las filas existentes.
ALTER TABLE command DROP CONSTRAINT ck_command_origin;
ALTER TABLE command ADD CONSTRAINT ck_command_origin CHECK (origin_kind IN ('user', 'task', 'system'));

-- Idempotencia por episodio (AP-16b): una sola orden de cada tipo por alerta y nodo; la reentrega del evento no la duplica.
CREATE UNIQUE INDEX uq_command_system_origin ON command (origin_id, node_id, kind) WHERE origin_kind = 'system';
