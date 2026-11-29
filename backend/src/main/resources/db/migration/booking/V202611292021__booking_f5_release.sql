-- Módulo booking · F5 (SPEC-025 R14–R16, DPR-082, LOTE-F5-02): liberación con fecha y motivo obligatorios, índices de las tareas
-- de lista de espera e inasistencia (la siembra de sus tareas vive en scheduling, DPR-088). Aditiva e idempotente sobre V202611291000.

-- DPR-082: ck_reservation_released pasa a ser bidireccional. Toda reserva 'released' lleva released_at y release_reason (el código
-- de F5 los llena al liberar); las filas previas que no los tengan se completan como liberadas por cierre.
UPDATE reservation SET released_at = COALESCE(released_at, cancelled_at, ends_at), release_reason = COALESCE(release_reason, 'closure')
 WHERE status = 'released' AND (released_at IS NULL OR release_reason IS NULL);
ALTER TABLE reservation
    DROP CONSTRAINT ck_reservation_released,
    ADD CONSTRAINT ck_reservation_released CHECK (
        (status = 'released') = (released_at IS NOT NULL AND release_reason IS NOT NULL));

-- Consulta: la tarea no_show_release busca reservas confirmadas sin check-in cuyo margen ya pasó, por hora de inicio.
CREATE INDEX ix_reservation_no_show ON reservation (starts_at) WHERE status = 'confirmed' AND checked_in_at IS NULL;

-- Consulta: inscritos de un evento en orden de llegada (listEventRegistrations, paginado por (registered_at, registration_id)).
CREATE INDEX ix_event_registration_event ON event_registration (event_id, registered_at, registration_id);
