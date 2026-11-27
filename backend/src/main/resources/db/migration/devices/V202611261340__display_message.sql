-- Módulo devices · F3 (FE-117, SD-04, DLT-016; SPEC-002 adenda 1.6.0). Mensaje manual o programado en la pantalla del nodo, con vigencia.
-- Cada emisión es una orden display_message (texto de 1 a 140, severidad y ttl_s de pantalla, command.v1); last_command_id apunta a la
-- última. node_id nulo: todos los nodos asignados al espacio. El mensaje programado lo emite la tarea command del planificador (SD-09).
CREATE TABLE display_message (
    display_message_id uuid NOT NULL,
    space_id uuid NOT NULL,
    node_id uuid,
    text text NOT NULL,
    severity text NOT NULL,
    starts_at timestamptz NOT NULL,
    ends_at timestamptz NOT NULL,
    status text NOT NULL DEFAULT 'scheduled',
    origin_kind text NOT NULL,
    origin_id uuid NOT NULL,
    last_command_id uuid,
    created_at timestamptz NOT NULL DEFAULT now(),
    cancelled_at timestamptz,
    CONSTRAINT pk_display_message PRIMARY KEY (display_message_id),
    CONSTRAINT fk_display_message_space FOREIGN KEY (space_id) REFERENCES space (space_id),
    CONSTRAINT fk_display_message_node FOREIGN KEY (node_id) REFERENCES node (node_id),
    CONSTRAINT fk_display_message_command FOREIGN KEY (last_command_id) REFERENCES command (command_id) ON DELETE SET NULL,
    CONSTRAINT ck_display_message_text CHECK (char_length(text) BETWEEN 1 AND 140),
    CONSTRAINT ck_display_message_severity CHECK (severity IN ('info', 'warning', 'critical')),
    CONSTRAINT ck_display_message_window CHECK (ends_at > starts_at),
    CONSTRAINT ck_display_message_status CHECK (status IN ('scheduled', 'active', 'finished', 'cancelled')),
    CONSTRAINT ck_display_message_cancel CHECK ((status = 'cancelled') = (cancelled_at IS NOT NULL)),
    CONSTRAINT ck_display_message_origin CHECK (origin_kind IN ('user', 'task'))
);
-- Consultas: próximos por emitir y listado del espacio.
CREATE INDEX ix_display_message_due ON display_message (starts_at) WHERE status IN ('scheduled', 'active');
CREATE INDEX ix_display_message_space ON display_message (space_id, starts_at DESC);

-- Purga por lotes: mensajes terminados o cancelados con más de 90 días (DLT-025); la ejecuta la tarea purge (SD-09).
CREATE PROCEDURE purge_display_message(p_batch integer DEFAULT 1000)
LANGUAGE plpgsql AS $$
DECLARE
    n integer;
BEGIN
    LOOP
        DELETE FROM display_message
         WHERE ctid IN (SELECT ctid FROM display_message
                         WHERE status IN ('finished', 'cancelled') AND ends_at < now() - interval '90 days'
                         LIMIT p_batch);
        GET DIAGNOSTICS n = ROW_COUNT;
        EXIT WHEN n = 0;
        COMMIT;
    END LOOP;
END
$$;
