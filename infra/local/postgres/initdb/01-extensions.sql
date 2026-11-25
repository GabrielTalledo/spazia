-- Extensiones de la base local (D-18: particiones; X-03/D-11: EXCLUDE con btree_gist). Solo se ejecuta al crear el volumen.
CREATE EXTENSION IF NOT EXISTS btree_gist;
CREATE SCHEMA IF NOT EXISTS partman;
CREATE EXTENSION IF NOT EXISTS pg_partman SCHEMA partman;
CREATE EXTENSION IF NOT EXISTS pg_cron;
