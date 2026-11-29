-- Módulo space · F5 (SPEC-030 R5, LOTE-F5-07, A15): la plantilla inicial de eventos se llama «Espacio de eventos», como fija la
-- especificación. Las plantillas son de FE-81 (el comentario de V202611291040 que cita FE-27 queda como estaba: Flyway no admite
-- reescribir una migración aplicada). Solo cambia la fila semilla si nadie la renombró.
UPDATE space_template SET name = 'Espacio de eventos', updated_at = now()
WHERE template_id = '00000000-0000-4000-8000-0000000000f5' AND name = 'Espacio para eventos';
