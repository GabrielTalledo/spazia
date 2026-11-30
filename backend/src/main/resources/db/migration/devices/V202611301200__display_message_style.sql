-- Módulo devices · CAMBIO-017. Tipo de mensaje en la pantalla del nodo (estilo o animación; command.v1 params.style), opcional:
-- nulo significa que el nodo usa la severidad. Aditiva; sin índice porque ninguna consulta filtra por estilo.
ALTER TABLE display_message ADD COLUMN style text NULL;
ALTER TABLE display_message ADD CONSTRAINT ck_display_message_style
    CHECK (style IS NULL OR style IN ('announcement', 'info', 'caution', 'warning', 'alert'));
