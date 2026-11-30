# Módulo `operations`

**Estado.** Manejadores del planificador: `PARTITION_MAINTENANCE` y `PURGE` (LOTE-F3-06), `MAINTENANCE_PLAN` y `DUMP` (LOTE-F4-07); rutas del plan de mantenimiento y del costo de nube. Tablero, incidencias, listas de verificación, enlace con alertas y escalamiento (LOTE-F5-06, SPEC-029). Activos y sesión de mantenimiento (LOTE-F5-07, SPEC-030). El estado de respaldos y los ensayos de restauración viven en `shared/metrics/backup`.

## 1. Responsabilidad
Tablero de tareas de operadores e incidencias. Fuente: 06 §3, D-24. Qué no hace: no lee tablas de otro módulo ni usa clases de `internal` ajenas.

## 2. API
Publica el puerto `operations.api.WorkItems` (lo implementa `internal/board`) y los eventos de §4; `operations.api.Assets` lo implementa `internal/assets` (SPEC-030). `operations/internal/` contiene el tablero y las incidencias (F5), los manejadores del planificador, el plan de mantenimiento (`maintenance/`), la copia lógica (`dump/`) y el costo de nube (`costs/`). Rutas REST: `GET /api/v1/costs`, las del plan de mantenimiento (sección F4) y las del tablero y las incidencias (sección F5). Dependencias permitidas, declaradas con `@ApplicationModule(allowedDependencies = …)`: `shared`, `shared :: web`, `space`, `audit`, `identity`, `alerting`, `devices`, `devices :: api`, `scheduling`, `assistant` y, desde LOTE-F5-05, `assistant :: api`, para implementar el ejecutor de tareas confirmadas `ProposedActionHandler` (`WorkItemActionHandler`). La prueba de módulos (CP-03) falla ante una dependencia fuera de esa lista, un ciclo o un acceso a `internal` ajeno.

## 3. Tablas
`work_item` (tablero de tres columnas con prioridad, `V1_12`), las tablas de F5 (`work_item_comment`, `work_item_event`, `work_item_check`, `incident`) y `backup_drill` (ensayos de restauración, `V202611261350`; su código reside en `shared/metrics/backup` porque `operations` no admite `shared :: web`). Los manejadores de purga y particiones no poseen tablas: borran en las de otros módulos y llaman a `maintain_log_partitions()`.

## 4. Eventos
Publica `IncidentReported`, `WorkItemAssigned` y `WorkItemOverdue`, que consume `notification`; no consume eventos de dominio. Cada cambio del plan de mantenimiento se audita con `AuditTrail` en la misma transacción (`operations.maintenance_plan.item_created`, `item_updated` e `item_deleted`).

## 5. Invariantes que protege
Hoy: la purga y el mantenimiento son idempotentes por ventana y acotados (lotes de 1000, máximo 500 por ejecución). El tablero verifica en el servidor el alcance por espacio (INV-05) y que la persona responsable, que es opcional, opere ese espacio.

## 6. Pruebas
`RetentionAndPartitionsTest` (2 500 filas vencidas y 3 vigentes: quedan 3), `ModuleBoundariesTest` (CP-03), `MaintenancePlanApiIT` y `MaintenancePlanHandlerIT` (plan), `LogicalDumpHandlerIT` y `PgDumpToolIT` (copia lógica), `CloudWatchCostSourceTest` y `CostProjectionTest` (costos).

## 7. Decisiones
D-02 (monolito modular), RNF-22 (fronteras verificadas); D-24. Dibujo de las dependencias: `docs/architecture/c4-components.md`.

## F3 · Mantenimiento y retención (LOTE-F3-06)
`PartitionMaintenanceHandler` llama a `maintain_log_partitions()` (función con privilegios del dueño): crea las particiones diarias de `app_log`, aplica la retención de 30 días y de 1 año en `audit_log`. `RetentionPurgeHandler` borra por lotes de 1000 (máx. 500 lotes por ejecución) `ai_call` a 90 días, `ai_conversation` vencida, sesiones vencidas y reservas de más de 12 meses (03 §8, DAT-03), además de las incidencias cerradas hace más de 2 años (SPEC-029). Ambos son idempotentes por ventana. Prueba: `RetentionAndPartitionsTest`. Especificación: `SPEC-018`.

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

## F5 · Tablero, incidencias y escalamiento (LOTE-F5-06, SPEC-029)
**Qué hace y por qué.** Convierte alertas, reportes de personas y el plan preventivo en trabajo con responsable, fecha y rastro (FE-15, FE-18 a FE-21, FE-24). Vive en `operations` y no en `scheduling`: el planificador no puede leer alertas ni personas sin crear ciclos (SPEC-029 §2.2, DPR-081).

| Paquete | Responsabilidad |
|---|---|
| [`board`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/operations/internal/board/WorkItemService.java) | Tareas, comentarios, historial y lista; único punto que crea y cambia una tarea |
| [`worklink`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/operations/internal/worklink/WorkLinkController.java) | Tarea desde una alerta o una incidencia |
| [`incident`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/operations/internal/incident/IncidentService.java) | Reporte, cuota diaria y transiciones |
| [`escalation`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/operations/internal/escalation/EscalationHandler.java) | Recordatorio y escalamiento de vencidas |

La tabla muestra que las reglas del estado de una tarea se concentran en un servicio: así la web, el plan preventivo y quien use el puerto dejan el mismo historial y la misma auditoría.

**Cómo fluye.**

```mermaid
flowchart LR
  A[Alerta] --> W[(work_item)]
  U[Reporte de incidencia] --> I[(incident)] --> W
  P[Plan preventivo] --> W
  W --> H[(work_item_event)]
  I -.IncidentReported.-> N[notification]
  W -.WorkItemAssigned y WorkItemOverdue.-> N
```

El diagrama muestra los tres orígenes de una tarea y que los avisos salen por eventos.

**Rutas** (bajo `/api/v1`): `work-items` (tablero de los espacios del actor); `spaces/{space_id}/work-items` con `comments`, `events` y `checks`; `spaces/{space_id}/alerts/{alert_id}/work-items`; `spaces/{space_id}/incidents` y su `work-items`; `me/incidents`. En la web: `/ops/board`, `/ops/incidents` y la tarea dentro del detalle de la alerta.

**Reglas que protege.**
- INV-05 y DLT-037: espacio visible fuera de alcance, 403; recurso de otro espacio o espacio no visible, 404.
- Una tarea abierta por alerta y por incidencia (índices únicos parciales). Desde las rutas de origen responde 409 con `Location` y `work_item_id`; desde `createWorkItem` con un vínculo ocupado, 422.
- No pasa a «Hecho» con puntos pendientes (422); cerrada, su lista no cambia (409). La lista admite hasta 30 puntos.
- Crear desde una incidencia la pasa a `in_progress`; cerrar la tarea la pasa a `resolved` si seguía en curso.
- La incidencia es solo texto: no hay campo de adjunto y otro tipo de contenido responde 415. El rol `user` reporta hasta 5 por día de Lima [SUPUESTO]; la siguiente responde 429.
- Cambiar la fecha límite deja otra vez pendientes el recordatorio y el escalamiento.

**Evidencia local** (2026-11-29, sin fila EV todavía). Suite del núcleo con 446 pruebas sin fallas y 4 de 5 escenarios de aceptación en verde (MEDIDO, retorno qa-02); el que falló motivó la corrección del 409, tras la cual `ModuleBoundariesTest` y `BoardFlowIT` suman 7 pruebas sin fallas (MEDIDO, retorno dev-backend-02). La repetición de ese escenario, la web contra el núcleo real y la nube están [NO VERIFICADO].

**Límite y retención.** Comentarios, puntos de la lista, tarea desde alerta o incidencia y alta o cambio de incidencia admiten 30 escrituras por minuto y persona (DLT-028, `BoardWriteLimit`); la siguiente responde 429 con `Retry-After`. La tarea programada de purga borra las incidencias cerradas hace más de 2 años [SUPUESTO] y, en su tarea, quita el enlace y el texto copiado del reporte (DPR-099).

**Preguntas de defensa de F5.**

8. **¿Por qué una alerta no puede tener dos tareas abiertas?** Para que el equipo no duplique la atención. Se comprueba antes de insertar y, si dos altas llegan a la vez, decide el índice único; la que pierde recibe la referencia de la existente. Ver [`WorkLinkController`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/operations/internal/worklink/WorkLinkController.java).
9. **¿Por qué la alerta no guarda su tarea?** `operations` ya depende de `alerting`; la dependencia inversa crearía un ciclo. El enlace se guarda en la tarea y `operations` sirve la ruta de la alerta. Ver [`WorkLinkController`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/operations/internal/worklink/WorkLinkController.java).
10. **¿Por qué hay un historial propio si existe `audit_log`?** El operador necesita ver quién cambió qué sin acceder a la traza de seguridad: `work_item_event` es la vista de trabajo y `audit_log`, la de auditoría. Ver [`WorkItemStore`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/operations/internal/board/WorkItemStore.java).
11. **¿Cómo se impide cerrar una tarea mientras otra persona cambia su lista?** Ambas operaciones bloquean la fila de la tarea antes de comprobar. Ver [`ChecklistService`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/operations/internal/board/ChecklistService.java) y [`BoardFlowIT`](../../../backend/src/test/java/pe/edu/pucp/tesis/spazia/operations/internal/board/BoardFlowIT.java).
12. **¿Cómo se evita repetir el aviso de vencimiento?** Cada etapa deja su marca de tiempo en la tarea y las filas se toman con `SKIP LOCKED`; el escalamiento exige 24 h [SUPUESTO] desde el primer aviso. Ver [`EscalationHandler`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/operations/internal/escalation/EscalationHandler.java).

## F5 · Activos y sesión de mantenimiento (LOTE-F5-07, SPEC-030, ADR-0025)
**Qué hace y por qué.** Registra los activos del espacio (bancas, luminarias, el nodo) para saber qué se reparó y cuándo (FE-26), y abre sobre un nodo una sesión de mantenimiento acotada por comandos de diagnóstico, sin consola, SSH ni túnel (FE-62, ADR-0025).

| Paquete | Responsabilidad |
|---|---|
| [`assets`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/operations/internal/assets/AssetService.java) | Alta, edición y ficha de activos (`asset`); implementa el puerto `operations.api.Assets` ([`JdbcAssets`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/operations/internal/assets/JdbcAssets.java)) |
| [`session`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/operations/internal/session/MaintenanceSessionService.java) | Apertura, comandos, cierre y vencimiento de `maintenance_session`; los comandos salen por `devices.api.MaintenanceCommands` |

La tabla muestra que ambos viven en `operations` porque son trabajo de mantenimiento; el envío al nodo sigue siendo de `devices`, que valida la lista cerrada.

**Rutas** (bajo `/api/v1`): `spaces/{space_id}/assets[/{asset_id}]` (GET, POST, PATCH; `operator` y `admin` del espacio); `nodes/{node_id}/maintenance-sessions` (GET, POST), `maintenance-sessions/{session_id}` con `close` y `commands` (solo `admin`).

**Reglas que protege.**
- INV-05 (R2, R4): el tablero acepta en una tarea solo un activo del mismo espacio y no retirado (`Assets.usable`); si no, 422 `asset_invalid` y la tarea no cambia. Pedido por la ruta de otro espacio, el activo responde 404. Los activos no se borran: se retiran.
- R3: la ficha (`AssetDetail`) lista las tareas del activo por creación descendente, con `closed_at` opcional en `WorkItemLink` (DPR-100, A13).
- Nombre único por espacio (409). Alta y cambio quedan en `audit_log` (`operations.asset.created`, `operations.asset.updated`).
- R8 a R12 (INV-06, SD-14): solo `admin`; motivo de 10 a 200 caracteres; una sesión abierta por nodo (409); vence a los 30 min [SUPUESTO] sin prórroga; hasta 30 comandos (`MaintenanceSessionStore.MAX_COMMANDS`). Un tipo fuera de la lista, texto libre o parámetro extra responde 400 sin fila en `command`; con la sesión vencida o cerrada, 409; con el nodo retirado o sin conexión, 409 con mensaje humano (DPR-100, A11).
- El barrido [`MaintenanceSessionSweep`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/operations/internal/session/MaintenanceSessionSweep.java) corre cada 30 s y marca `expired` (R12: en 1 min o menos). Apertura, cada comando, cierre y vencimiento dejan su fila en `audit_log` (`operations.maintenance_session.{opened,command_sent,closed,expired}`); la del comando se escribe en la misma transacción que inserta la orden, antes de publicarla, y un comando rechazado por `devices` (400 o 409) deja `command_rejected`. Al cerrar o vencer la sesión, `MaintenanceCommands.cancelPending` pasa a `expired`, con el código `session_ended`, las órdenes aún `created` o `sent`, en la misma transacción, y el detalle del cierre o vencimiento lleva `commands_cancelled`.
- Métricas: `spazia_maintenance_sessions_total{outcome}` y `spazia_maintenance_commands_total{type,state}`.

Decisión: el vencimiento se hace con un `@Scheduled` del módulo cada 30 s y no con una fila del planificador, porque basta un barrido idempotente (DPR-100, A5); alternativa descartada: una tarea en `scheduling`, que exigiría semilla y migración.
Decisión: la validación 422 del activo vive en el tablero (`WorkItemService`), que consulta `operations.api.Assets`; así el puerto lo usan igual la web y el plan preventivo (DPR-100, A3).

**Pruebas.** [`AssetFlowIT`](../../../backend/src/test/java/pe/edu/pucp/tesis/spazia/operations/internal/assets/AssetFlowIT.java) (activo de otro espacio o retirado → 422 y la tarea igual; la ficha lista sus tareas; 2 filas de auditoría) y [`MaintenanceSessionIT`](../../../backend/src/test/java/pe/edu/pucp/tesis/spazia/operations/internal/session/MaintenanceSessionIT.java) (operador 403; `shell`, parámetro extra u ocupación 400 sin orden; vencida 409 con `expired` y auditoría completa).

**Preguntas de defensa de F5-07.**

13. **¿Por qué no hay un túnel de mantenimiento?** Un túnel o SSH abre una superficie de ataque entrante (SD-14); la sesión solo admite diagnósticos de una lista cerrada, con vigencia corta y auditados (ADR-0025). Ver [`MaintenanceSessionService`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/operations/internal/session/MaintenanceSessionService.java).
14. **¿Cómo se impide enlazar un activo de otro espacio?** El tablero valida con `Assets.usable(spaceId, assetId)`, que filtra por el espacio de la tarea. Ver [`AssetFlowIT`](../../../backend/src/test/java/pe/edu/pucp/tesis/spazia/operations/internal/assets/AssetFlowIT.java).

## F5 · Cimientos (LOTE-F5-01)
La migración [`V202611291050`](../../../backend/src/main/resources/db/migration/operations/V202611291050__operations_f5.sql) crea incidencias (solo texto), activos, y comentarios, historial y listas del tablero; las claves foráneas compuestas con `space_id` impiden enlaces entre espacios (INV-05). El lote publica [`WorkItems`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/operations/api/WorkItems.java) y [`Assets`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/operations/api/Assets.java), con la autorización dentro de `operations`.
