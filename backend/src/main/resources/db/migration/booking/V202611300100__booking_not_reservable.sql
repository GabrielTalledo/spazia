-- Módulo booking · F5 (SPEC-030 R5 y R6, FE-81, LOTE-F5-07): espacios que no admiten reservas. Un espacio creado con una plantilla
-- de perfil reservable=false no recibe política y queda aquí; fijar después su política de reservas lo vuelve reservable. Aditiva.
CREATE TABLE booking_disabled_space (
    space_id uuid NOT NULL,
    disabled_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT pk_booking_disabled_space PRIMARY KEY (space_id),
    CONSTRAINT fk_booking_disabled_space_space FOREIGN KEY (space_id) REFERENCES space (space_id)
);
-- Sin índice extra: la única consulta (¿admite reservas el espacio?) usa la clave primaria.
