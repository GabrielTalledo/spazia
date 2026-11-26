# OpenTofu · `environment`

Entorno desplegable parametrizado (`prod`, `test`): red, instancia sin estado en un grupo de autoescalado con
autorreparación, base de datos administrada, CDN y alarmas. Destruir la instancia no pierde datos ni configuración.

**Estado.** Estructura de F0: encendido por fases con `power_on` (apagar es destruir este conjunto; la base toma instantánea final), perfiles de base con `db_mode` (`rds` = P2, `container` = P1) y `db_multi_az` (P3), CDN con `cdn_pricing_mode` (`pay_as_you_go` por defecto), `waf_enabled` y red con subredes privadas para la base. Los recursos se escriben en F1; nunca se aplica sin orden del tesista.

## Ventanas (SPEC-007 R13 a R25)

- Abrir: `tofu apply -var=environment=prod -var=power_on=true -var=alarm_cpu_credit_balance_min=<medido>`. Con `db_restore_snapshot_identifier` restaura la base de la ventana anterior.
- Cerrar en dos pasos: 1) `db_final_snapshot_stamp=<AAAAMMDDhhmm>` con `power_on=true` (fija el nombre de la instantanea final `spazia-prod-final-<sello>`); 2) `power_on=false`.
- `waf_enabled` (10,13 USD/mes) y `power_on` valen false por defecto; el estado queda en el parametro `/tesis-spazia/prod/environment/state`, que lee la CI.
- Despliegue de la imagen y de la web: `.github/workflows/deploy.yml` y `scripts/deploy/`.

## Salud y humo de la ventana
El núcleo expone `GET /api/v1/health`. La imagen la consulta con su `HEALTHCHECK` (cabecera de origen incluida) y el vigilante de la instancia lee ese estado de Docker; la sonda de `persistent` usa la misma ruta por la CDN. Humo de la PARADA B: `https://<dominio de la CDN>/api/v1/health` → 200; desde la instancia, `curl http://127.0.0.1/api/v1/health` sin cabecera → 403 (R30); la IP elástica sin respuesta desde Internet (R14). La alarma de créditos solo existe si `alarm_cpu_credit_balance_min` tiene valor (DLT-020).

## Conexión a la base y modo `db_bootstrap` (SPEC-007 R34 a R40, ADR-0009)
- La instancia ejecuta `spazia-db-init` antes del núcleo: descarga el paquete de CA de RDS, espera la base y, con el modo activo, aplica `bootstrap.sql` como administrador y fija las contraseñas de `spazia_owner` y `spazia_app` (verificadores SCRAM). Sin la marca `/run/spazia/db-ready` el núcleo no arranca.
- `db_bootstrap`: `auto` (por defecto; activo solo si la base es nueva), `always` (fuerza: base nueva o rotación) y `never` (retira el permiso `ReadDbMasterSecret` del rol). Tras comprobar el *bootstrap*, reaplicar con `never`.
- Grupo de parámetros nuevo (`rds.force_ssl`, `shared_preload_libraries`, `cron.database_name`): los dos últimos son estáticos; tras crear el grupo hay que **reiniciar la base** antes de renovar la instancia (si no, la unidad falla con «reinicie la base» y reintenta cada 20 s).
- Rotación: subir `db_role_password_version` en `persistent` y aplicar `environment` con `db_bootstrap=always`.
- Comprobar en ventana, por Session Manager: `/usr/local/lib/spazia/db-check.sh` (extensiones, `cron.job`, `ssl`). El límite de permisos (`bootstrap`) debe estar aplicado antes.
