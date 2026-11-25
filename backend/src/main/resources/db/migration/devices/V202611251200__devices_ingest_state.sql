-- Módulo devices · estado de ingesta del nodo (LOTE-F1-04, SPEC-006 R45 y R46, INV-15). Migración aditiva: solo agrega columnas nulas.
-- Presencia: indicio monótono que no cambia el estado de enlace. Cuarentena: estado de la protección por tasa del núcleo.
ALTER TABLE node
    ADD COLUMN presence_event text,
    ADD COLUMN presence_at timestamptz,
    ADD COLUMN quarantine_state text,
    ADD COLUMN quarantined_at timestamptz,
    ADD CONSTRAINT ck_node_presence_event CHECK (presence_event IN ('connected', 'disconnected')),
    ADD CONSTRAINT ck_node_quarantine_state CHECK (quarantine_state IN ('quarantined', 'cut'));
