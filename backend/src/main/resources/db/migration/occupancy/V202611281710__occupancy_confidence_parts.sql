-- Módulo occupancy · LOTE-F4-07 (ADR-0024 P3, SPEC-024 §7.2, R11, R13): confianza de cada conteo y partes del resultado
-- de una sesión de validación, que llegan por la ingesta en trozos de ≤ 60 muestras.

-- Media de las puntuaciones aceptadas; nula = «sin dato», nunca 0 por falta de detecciones (INV-03). La tabla está
-- particionada: la columna y la restricción en la tabla madre se propagan a todas sus particiones.
ALTER TABLE occupancy_count
    ADD COLUMN confidence real,
    ADD CONSTRAINT ck_occupancy_count_confidence CHECK (confidence IS NULL OR confidence BETWEEN 0 AND 1);

-- La clave compuesta con space_id permite la referencia por (space_id, session_id) de la tabla de partes (06 §9, SD-07).
ALTER TABLE validation_session
    ADD CONSTRAINT uq_validation_session_space_id UNIQUE (space_id, session_id);

-- Una fila por parte recibida: la clave (session_id, part) hace que una parte repetida no sume dos veces (INV-02).
-- samples cuenta las muestras de la parte; sums guarda {zona: {sum, n, ok}} para calcular auto_counts al completar.
CREATE TABLE validation_session_part (
    space_id uuid NOT NULL,
    session_id uuid NOT NULL,
    part smallint NOT NULL,
    parts smallint NOT NULL,
    samples smallint NOT NULL,
    sums jsonb NOT NULL,
    received_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT pk_validation_session_part PRIMARY KEY (session_id, part),
    CONSTRAINT fk_validation_session_part_session FOREIGN KEY (space_id, session_id)
        REFERENCES validation_session (space_id, session_id) ON DELETE CASCADE,
    CONSTRAINT ck_validation_session_part_range CHECK (1 <= part AND part <= parts AND parts <= 12),
    CONSTRAINT ck_validation_session_part_samples CHECK (samples BETWEEN 1 AND 60),
    CONSTRAINT ck_validation_session_part_sums CHECK (jsonb_typeof(sums) = 'object' AND octet_length(sums::text) <= 16384)
);
