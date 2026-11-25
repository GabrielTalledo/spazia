# Entorno local

Servicios para desarrollar sin la nube (RNF-21). Hoy: PostgreSQL 18 con `pg_partman`, `pg_cron` y `btree_gist`
(imagen propia en `postgres/`, base fijada por *digest*). Desde LOTE-F1-04, un emulador de SQS (ElasticMQ 1.7.1, puerto 9324) con la cola `tesis-spazia-local-ingest` y su cola de fallidos (`maxReceiveCount` 5). El bróker MQTT local se agrega con el lote del nodo.

## Uso
```text
cp infra/local/compose.env.example infra/local/compose.env      # definir SPAZIA_DB_PASSWORD (archivo ignorado por Git)
docker compose --env-file infra/local/compose.env -f infra/local/compose.yaml up -d --build
docker compose -f infra/local/compose.yaml down -v               # borra también el volumen
```

`SPAZIA_DB_PASSWORD` es obligatoria: con el archivo de ejemplo sin completar, `docker compose ... config` se detiene con error a propósito, para que la base nunca arranque con una clave vacía.

La base escucha solo en `127.0.0.1` (puerto 5432 por defecto). Las extensiones se crean al inicializar el volumen
(`bootstrap.sql` del núcleo, montado como `01-bootstrap.sql`; `postgres/initdb/02-passwords.sh` fija las contraseñas de `spazia_owner` y `spazia_app` desde `SPAZIA_OWNER_PASSWORD` y `SPAZIA_APP_PASSWORD`); `pg_cron` queda precargado en la base indicada por `SPAZIA_DB_NAME`.
Las semillas versionadas solo contienen catálogos técnicos, nunca datos de lugares reales.

**Núcleo en Windows.** Tomcat abre una conexión de bucle local con un *socket* de dominio Unix en el directorio temporal; si esa ruta es larga o tiene nombres cortos de 8.3, el arranque (`./mvnw spring-boot:run` o las pruebas) falla con «Unable to establish loopback connection». Se evita apuntando ese directorio a una ruta corta del repositorio antes de arrancar:
```text
export JAVA_TOOL_OPTIONS="-Djdk.net.unixdomain.tmpdir=<repo>/backend/target"     # Git Bash
$env:JAVA_TOOL_OPTIONS = "-Djdk.net.unixdomain.tmpdir=<repo>\backend\target"     # PowerShell
```

**Estado.** Verificado el 2026-11-25: PostgreSQL 18.7, `btree_gist` 1.8, `pg_cron` 1.6 y `pg_partman` 5.5.1 [MEDIDO].

## Esquema
Con la base arriba y las contraseñas definidas, `sh scripts/db-migrate` aplica `bootstrap.sql` si falta y las migraciones de Flyway (ADR-0002). Runbook de volcado y restauración: `docs/runbooks/db-migration.md`.
