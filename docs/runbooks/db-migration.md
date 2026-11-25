# Migración de la base: volcado previo y restauración

Procedimiento de ADR-0002 §4 y RNF-08 (DLT-013). Se aplica antes de toda migración en `prod`; el ensayo local sirve de prueba de restauración (PV-05 completo en F6).

## Antes de migrar
1. Comprobar que el volcado puede tomarse: `pg_dump` de la misma versión mayor que el servidor (PostgreSQL 18).
2. Tomar el volcado en formato personalizado: `pg_dump -U <admin> -d <base> -Fc -f spazia.dump`.
3. Guardar los conteos por tabla (consulta del paso de comprobación) para compararlos después.

## Restaurar en una base nueva
1. `createdb -U <admin> <base_nueva>`.
2. Si la base nueva está en otro servidor, correr antes `bootstrap.sql` (roles y extensiones; contraseñas desde el secreto del entorno).
3. `pg_restore -U <admin> -d <base_nueva> spazia.dump` (conserva los dueños; los roles deben existir).
4. En una base cuyo nombre no es `cron.database_name`, `pg_restore` informa 7 errores sobre `pg_cron` (extensión, `cron.job` y permisos): son esperados; los trabajos solo viven en la base configurada para `pg_cron`. Cualquier otro error detiene el procedimiento.

## Comprobación final
Los conteos por tabla (`public` y `partman`, sin particiones hijas) deben ser iguales en origen y destino, y `pg_inherits` debe tener el mismo número de particiones.

## Cómo deshacer
Si un conteo difiere, no apuntar la aplicación a la base nueva: seguir con la original y conservar el volcado para el análisis.

## Ensayo en la Compose local (2026-11-25, MEDIDO)
Comandos: `docker compose -f infra/local/compose.yaml up -d --build --wait` con volumen nuevo; `sh scripts/db-migrate`; `pg_dump -Fc`; `createdb spazia_restore`; `pg_restore`; conteo por tabla en ambas bases.
```
bootstrap: presente / migraciones: 16 archivos aplicados como spazia_owner / tablas de public (sin particiones): 47
pg_dump: 483 783 bytes; pg_restore: 7 errores, todos de pg_cron (esperados)
tablas contadas: 56 (public + partman) en origen y en destino; diff de conteos: sin diferencias
filas distintas de cero: partman.part_config=7, public.variable_catalog=4; pg_inherits: 326 en el destino; dueño de public.space: spazia_owner
```
Límite: el ensayo tiene pocas filas (la semilla y la configuración de particiones); la restauración con datos de volumen se mide en F6.
