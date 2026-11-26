-- Módulo devices · nombre legible del nodo (SPEC-009 R1, FE-45): aditiva, nula y sin índice (no se filtra ni se ordena por ella).
ALTER TABLE node ADD COLUMN display_name varchar(80);
