-- Módulo shared · registro de publicaciones de eventos de dominio de Spring Modulith (LOTE-F1-06, FE-58, modules.md §1).
-- Esquema v2 oficial de spring-modulith-events-jdbc 2.1.x (versions.md); es infraestructura del marco, sin space_id.
-- Los eventos se guardan en la transacción del emisor y se marcan completos al terminar el oyente.
CREATE TABLE IF NOT EXISTS event_publication (
    id UUID NOT NULL,
    listener_id TEXT NOT NULL,
    event_type TEXT NOT NULL,
    serialized_event TEXT NOT NULL,
    publication_date TIMESTAMP WITH TIME ZONE NOT NULL,
    completion_date TIMESTAMP WITH TIME ZONE,
    status TEXT,
    completion_attempts INT,
    last_resubmission_date TIMESTAMP WITH TIME ZONE,
    PRIMARY KEY (id),
    CONSTRAINT ck_event_publication_status CHECK (status IS NULL OR status IN ('PUBLISHED','PROCESSING','COMPLETED','FAILED','RESUBMITTED'))
);
CREATE INDEX IF NOT EXISTS event_publication_serialized_event_hash_idx ON event_publication USING hash (serialized_event);
CREATE INDEX IF NOT EXISTS event_publication_by_completion_date_idx ON event_publication (completion_date);
