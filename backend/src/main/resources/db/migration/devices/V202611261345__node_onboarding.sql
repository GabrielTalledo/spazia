-- Módulo devices · F3 (FE-52, RNF-10, ADR-0014; SPEC-002 adenda 1.6.0). Alta guiada del nodo: registro, certificado, política,
-- asignación y primera publicación. El nodo genera su clave y envía solo la solicitud de firma (CSR): la clave privada nunca pasa por
-- la plataforma. Se guarda el identificador del certificado, no su contenido. Criterio RNF-10: primera publicación <= 15 min del alta.
-- Sin space_id: la asignación vive en node_assignment (paso assignment); así se conserva la lista cerrada de tablas con space_id nulo.
CREATE TABLE node_onboarding (
    node_onboarding_id uuid NOT NULL,
    node_id uuid NOT NULL,
    status text NOT NULL DEFAULT 'in_progress',
    step text NOT NULL DEFAULT 'register',
    certificate_id text,
    error_code text,
    started_at timestamptz NOT NULL DEFAULT now(),
    first_published_at timestamptz,
    finished_at timestamptz,
    CONSTRAINT pk_node_onboarding PRIMARY KEY (node_onboarding_id),
    CONSTRAINT fk_node_onboarding_node FOREIGN KEY (node_id) REFERENCES node (node_id),
    CONSTRAINT ck_node_onboarding_status CHECK (status IN ('in_progress', 'completed', 'failed')),
    CONSTRAINT ck_node_onboarding_step CHECK (step IN ('register', 'certificate', 'policy', 'assignment', 'first_publish', 'done')),
    CONSTRAINT ck_node_onboarding_done CHECK ((status = 'completed') = (step = 'done' AND first_published_at IS NOT NULL)),
    CONSTRAINT ck_node_onboarding_finished CHECK ((status = 'in_progress') = (finished_at IS NULL)),
    CONSTRAINT ck_node_onboarding_certificate CHECK (certificate_id IS NULL OR certificate_id ~ '^[0-9a-f]{64}$')
);
-- Un alta en curso por nodo.
CREATE UNIQUE INDEX uq_node_onboarding_active ON node_onboarding (node_id) WHERE status = 'in_progress';
CREATE INDEX ix_node_onboarding_started ON node_onboarding (started_at DESC);
