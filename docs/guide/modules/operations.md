# Módulo `operations`

**Estado.** Manejadores del planificador: `PARTITION_MAINTENANCE` y `PURGE` (LOTE-F3-06), `MAINTENANCE_PLAN` y `DUMP` (LOTE-F4-07); rutas del plan de mantenimiento y del costo de nube. El tablero (`work_item`) tiene tabla, pero todavía no rutas en el núcleo. El estado de respaldos y los ensayos de restauración viven en `shared/metrics/backup`.

## 1. Responsabilidad
Tablero de tareas de operadores e incidencias. Fuente: 06 §3, D-24. Qué no hace: no lee tablas de otro módulo ni usa clases de `internal` ajenas.

## 2. API
No publica API para otros módulos (el paquete raíz solo contiene `package-info.java`); `operations/internal/` contiene los manejadores del planificador, el plan de mantenimiento (`maintenance/`), la copia lógica (`dump/`) y el costo de nube (`costs/`). Rutas REST: `GET /api/v1/costs` y las del plan de mantenimiento (sección F4). Dependencias permitidas, declaradas con `@ApplicationModule(allowedDependencies = …)`: `shared`, `shared :: web`, `space`, `audit`, `identity`, `alerting`, `devices`, `scheduling`, `assistant`. La prueba de módulos (CP-03) falla ante una dependencia fuera de esa lista, un ciclo o un acceso a `internal` ajeno.

## 3. Tablas
`work_item` (tablero de tres columnas con prioridad, `V1_12`) y `backup_drill` (ensayos de restauración, `V202611261350`; su código reside en `shared/metrics/backup` porque `operations` no admite `shared :: web`). Los manejadores de purga y particiones no poseen tablas: borran en las de otros módulos y llaman a `maintain_log_partitions()`.

## 4. Eventos
No publica ni consume eventos de dominio. Cada cambio del plan de mantenimiento se audita con `AuditTrail` en la misma transacción (`operations.maintenance_plan.item_created`, `item_updated` e `item_deleted`).

## 5. Invariantes que protege
Hoy: la purga y el mantenimiento son idempotentes por ventana y acotados (lotes de 1000, máximo 500 por ejecución). El tablero protegerá que cada tarea tenga responsable y alcance de espacio verificados cuando se implemente.

## 6. Pruebas
`RetentionAndPartitionsTest` (2 500 filas vencidas y 3 vigentes: quedan 3), `ModuleBoundariesTest` (CP-03), `MaintenancePlanApiIT` y `MaintenancePlanHandlerIT` (plan), `LogicalDumpHandlerIT` y `PgDumpToolIT` (copia lógica), `CloudWatchCostSourceTest` y `CostProjectionTest` (costos).

## 7. Decisiones
D-02 (monolito modular), RNF-22 (fronteras verificadas); D-24. Dibujo de las dependencias: `docs/architecture/c4-components.md`.

## F3 · Mantenimiento y retención (LOTE-F3-06)
`PartitionMaintenanceHandler` llama a `maintain_log_partitions()` (función con privilegios del dueño): crea las particiones diarias de `app_log`, aplica la retención de 30 días y de 1 año en `audit_log`. `RetentionPurgeHandler` borra por lotes de 1000 (máx. 500 lotes por ejecución) `ai_call` a 90 días, `ai_conversation` vencida, sesiones vencidas y reservas de más de 12 meses (03 §8, DAT-03). Ambos son idempotentes por ventana. Prueba: `RetentionAndPartitionsTest`. Especificación: `SPEC-018`.

## Costo de nube (FE-93)
`CloudCostSource` tiene dos fuentes: ninguna (por omisión) y `CloudWatchCostSource` con `spazia.costs.cloud.source=cloudwatch` (`SPAZIA_COSTS_CLOUD_SOURCE`), que lee `AWS/Billing EstimatedCharges` por `ServiceName` en us-east-1 con `GetMetricData` y degrada a vacío ante cualquier error. Prueba: `CloudWatchCostSourceTest` (cliente doble).

## F4 · Plan de mantenimiento y copia lógica (LOTE-F4-07, SPEC-024 R15 y R16)
**Plan de mantenimiento** (FE-18, SPEC-024 §2.4). [`MaintenancePlanController`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/operations/internal/maintenance/MaintenancePlanController.java) sirve dos ámbitos con las mismas operaciones (listar, crear, modificar y borrar un elemento).

| Ámbito | Ruta | Quién | Fuera de alcance |
|---|---|---|---|
| General (`space_id` nulo) | `/api/v1/maintenance-plan[/{plan_item_id}]` | solo `admin` (DLT-017) | 403 |
| De un espacio | `/api/v1/spaces/{space_id}/maintenance-plan[/{plan_item_id}]` | `operator` y `admin`, según `SpaceAccessPolicy` (INV-05) | 403 si el espacio es visible; 404 si no lo es o si el elemento pertenece a otro ámbito (DLT-037) |

La tabla muestra que el alcance se decide en el servidor y que un elemento de otro ámbito se trata como inexistente.

- [`MaintenancePlanRules`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/operations/internal/maintenance/MaintenancePlanRules.java) valida el cuerpo (400 con `FieldIssue`): sin campos ajenos al contrato, título de 1 a 120 caracteres, descripción hasta 1000, activo hasta 120, `every_days` de 1 a 366, `next_due` con formato `AAAA-MM-DD` y `active` booleano. El `space_id` del cuerpo debe coincidir con el de la ruta, y el plan general no lo admite.
- Modificar y borrar bloquean la fila (`FOR UPDATE`) dentro del ámbito de la ruta; borrar desvincula las órdenes de `work_item` que la citaban (quedan con `plan_item_id` nulo) y anota cuántas en el detalle de la auditoría ([`MaintenancePlanStore`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/operations/internal/maintenance/MaintenancePlanStore.java)).
- [`MaintenancePlanHandler`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/operations/internal/maintenance/MaintenancePlanHandler.java) crea una orden en `work_item` por cada elemento activo vencido y adelanta su fecha; es idempotente por `(task_run_id, plan_item_id)`.

**Copia lógica** ([`LogicalDumpHandler`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/operations/internal/dump/LogicalDumpHandler.java), ADR-0017): `pg_dump -Fc`, subida a `daily/` (y `weekly/` el día configurado), y tamaño y SHA-256 en `logical_dump`. Si falla no queda fila; el motor reintenta y, agotados los intentos, `TaskRunFinished` permite que `notification` avise. Configuración `spazia.operations.dump.*`.
- [`PgDumpTool`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/operations/internal/dump/PgDumpTool.java) se conecta con el rol y la URL de la aplicación (`spring.datasource.*`). La contraseña viaja por `PGPASSWORD` en el entorno del proceso, nunca en la línea de órdenes; `sslmode` y `sslrootcert` de la URL pasan a `PGSSLMODE` y `PGSSLROOTCERT`, de modo que la copia exige el mismo TLS que la aplicación. Excluye los datos de `cron.*` (protegidos por RLS; su definición sí se copia), descarta la salida del proceso y lo corta a los 30 min.
- Para que ese rol pueda leerlo todo, la migración `shared/V202611281800__shared_logical_dump_grants.sql` concede a `spazia_app` `SELECT` sobre el historial de Flyway, las tablas plantilla de `pg_partman` y, por privilegios por omisión, las plantillas y secuencias futuras; `db/bootstrap/bootstrap.sql` le da uso del esquema `partman` y lectura de su configuración. Son permisos de lectura: el rol sigue sin poder alterar el esquema.
- La imagen del núcleo (`backend/Dockerfile`) incluye el cliente `pg_dump` de la misma versión mayor que la base (18), tomado de la imagen oficial de PostgreSQL; la construcción falla si cambia la versión mayor o falta una biblioteca.
- **Tablas** (`V202611281320__operations_f4`): `maintenance_plan_item`, `logical_dump` y las columnas de origen de `work_item`.
- `PgDumpToolIT` comprueba sobre la base de prueba que el rol de la aplicación vuelca todas las tablas y que el archivo resultante se puede leer, y que se conservan las exigencias de TLS de la URL. La copia hacia el depósito en la nube y su ejecución en el servidor desplegado están [NO VERIFICADO]. Una copia generada no equivale a una restauración probada.

```mermaid
flowchart LR
  T[Tarea dump] --> P[pg_dump] --> H[SHA-256] --> S[(daily y weekly)] --> R[(logical_dump)]
```

## Preguntas de defensa
1. **¿Por qué la purga borra por lotes y con tope?** Un `DELETE` único sobre millones de filas bloquea y llena el registro de transacciones; 1000 filas por lote y 500 lotes por ejecución acotan la carga y el resto se completa en la ventana siguiente.
2. **¿Por qué el mantenimiento de particiones es una función de la base?** Necesita privilegios del dueño (crear particiones y quitar `UPDATE`/`DELETE` a las nuevas); la aplicación solo recibe `EXECUTE` (`SECURITY DEFINER`).
3. **¿Qué datos se purgan y con qué plazo?** `ai_call` a 90 días, conversaciones vencidas, sesiones vencidas y reservas de más de 12 meses (03 §8).

4. **¿Qué pasa si la copia falla a medias?** Se borra el temporal, se audita el fallo y no se registra una copia inexistente; el motor reintenta. Ver [`LogicalDumpHandler`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/operations/internal/dump/LogicalDumpHandler.java) y [`LogicalDumpHandlerIT`](../../../backend/src/test/java/pe/edu/pucp/tesis/spazia/operations/internal/dump/LogicalDumpHandlerIT.java).
5. **¿Por qué un reintento no duplica órdenes de mantenimiento?** Hay un índice único por ejecución y elemento del plan. Ver [`MaintenancePlanHandlerIT`](../../../backend/src/test/java/pe/edu/pucp/tesis/spazia/operations/internal/maintenance/MaintenancePlanHandlerIT.java).
6. **¿Por qué la copia lógica usa el rol de la aplicación y no el del dueño?** Así el núcleo no guarda credenciales capaces de alterar el esquema; a cambio, ese rol recibe solo permisos de lectura sobre lo que no escribe, y la prueba exige que el archivo contenga los datos de todas las tablas salvo los de `cron`. Ver [`PgDumpTool`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/operations/internal/dump/PgDumpTool.java) y [`PgDumpToolIT`](../../../backend/src/test/java/pe/edu/pucp/tesis/spazia/operations/internal/dump/PgDumpToolIT.java).
7. **¿Cómo se impide que un operador edite el plan general o el de otro espacio?** El plan general exige `admin`; el de un espacio pasa por `SpaceAccessPolicy`, y el elemento se busca dentro del ámbito de la ruta, de modo que uno ajeno responde 404. Ver [`MaintenancePlanController`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/operations/internal/maintenance/MaintenancePlanController.java) y [`MaintenancePlanApiIT`](../../../backend/src/test/java/pe/edu/pucp/tesis/spazia/operations/internal/maintenance/MaintenancePlanApiIT.java).
