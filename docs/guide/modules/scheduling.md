# Módulo `scheduling`

**Estado.** F3: planificador implementado (SPEC-014, LOTE-F3-02). Desde LOTE-F4-07 publica `TaskRunFinished`. En LOTE-F5-02, `scheduling/V202611292022__scheduling_booking_tasks.sql` siembra las tareas globales de `booking`: `waitlist_offers` (cada minuto), `no_show_release` y `reservation_series` (diaria); sus manejadores viven en `booking` y se registran por `scheduling.api` (DPR-088 b, SPEC-025 §2.2). LOTE-F5-06 suma la tarea `work_item_escalation` y amplía `maintenance_plan` (§8).

## 1. Responsabilidad
Programa tareas periódicas o de fecha fija por espacio o globales y las ejecuta una sola vez por ventana aunque haya varias réplicas. Fuente: 06 §3, D-16, SD-09, FE-118. Qué no hace: no implementa las tareas. Cada módulo dueño aporta su `ScheduledTaskHandler`: REPORT, BULLETIN, RECALC y DAILY_OPS_REPORT (`reporting`), NOTICE (`notification`), COMMAND y CERT_EXPIRY (`devices`), y PURGE, PARTITION_MAINTENANCE, MAINTENANCE_PLAN, WORK_ITEM_ESCALATION y DUMP (`operations`). Un tipo sin manejador queda omitido, sin error ni reintento (`TaskEngine`).

## 2. API
- SPI pública: `ScheduledTaskHandler` (`type()` y `run(TaskContext)`) y el catálogo `TaskType`. Una excepción del manejador programa el reintento.
- Rutas REST (OpenAPI 1.6.0):
  - `GET|POST /scheduled-tasks` y `PATCH /scheduled-tasks/{id}`: escritura solo de `admin`. `operator` lee con `space_id`.
  - `GET /scheduled-tasks/{id}/runs`: historial.
  - `GET|POST /spaces/{id}/scheduled-tasks` y `PATCH /spaces/{id}/scheduled-tasks/{id}`: `operator` solo con `report`, `bulletin`, `notice` y `command`.
- Dependencias permitidas: `shared`, `shared :: web`, `space`, `audit`.

## 3. Tablas
- F4 (`V202611281500__scheduling_daily_ops_task.sql`): siembra, de forma idempotente, la tarea global `DAILY_OPS_REPORT` a las 06:00 de America/Lima [SUPUESTO de hora]; `scheduled_task.created_by` admite nulo solo para estas tareas sembradas por el sistema, y las creadas por la API siguen guardando a su autor.
- `scheduled_task`: expresión de cinco campos o `run_at`, zona horaria y `next_run_at`.
- F5 (`operations/V202611292210__operations_work_item_escalation_task.sql`): siembra, de forma idempotente, la tarea global `work_item_escalation` cada 15 min [SUPUESTO].
- `task_run`: una fila por ventana con `uq_task_run_window`, estado, intento, error y `retry_at`.

## 4. Eventos
Publica `TaskRunFinished` (ejecución, tarea, espacio opcional, tipo, estado y horas) cuando el estado queda definitivo: éxito, o fallo sin más reintentos. Se publica en la misma transacción que fija el estado; no se publica por un intento con reintento pendiente ni por una ventana omitida. Lo consumen `integration` (*webhook* `task_run.finished`, solo con espacio) y `notification` (aviso si falla la copia lógica). Además, el módulo audita altas y cambios con `AuditTrail` (`scheduled_task.created` y `scheduled_task.updated`).

```mermaid
flowchart LR
  P[Ventana reclamada] --> H[Manejador]
  H -->|éxito o sin más reintentos| F[Estado final y TaskRunFinished]
  H -->|fallo con reintentos| R[retry_at]
```

**Límite abierto.** Los oyentes persistidos (`@ApplicationModuleListener`) dejan su publicación en `event_publication` hasta completarla, pero el núcleo todavía no reenvía las publicaciones incompletas: no hay reenvío al arrancar ni tarea que las recorra. Si el proceso cae, o el oyente falla, entre la confirmación del hecho y su manejo, el *webhook* o el aviso de esa ejecución no se genera, aunque el estado de la tarea sí queda registrado.

## 5. Invariantes que protege
- Una ventana, una ejecución: la transacción corta reclama con `FOR UPDATE SKIP LOCKED`, abre la ejecución con `ON CONFLICT DO NOTHING` y avanza `next_run_at`. El manejador corre fuera del bloqueo.
- Hay 3 reintentos con espera exponencial desde 60 s. Una ejecución en curso por más de 15 min pasa a fallida con reintento.

## 6. Pruebas
- `SchedulerTest`:
  - CP-13: dos motores concurrentes dejan una ejecución.
  - Una falla deja el intento y `retry_at`, y el reintento sube el intento.
  - `operator` recibe 403 con una purga o en un espacio ajeno, y 404 si el espacio no existe.
- `TaskRunFinishedTest` (publicación solo con estado definitivo).
- `ModuleBoundariesTest` (CP-03).

## 7. Decisiones
- D-02, D-16, RNF-22, DLT-017, DLT-036 y DLT-037.
- Los tipos de plataforma (`PURGE`, `DUMP`, `CERT_EXPIRY`, `PARTITION_MAINTENANCE`, `DAILY_OPS_REPORT`) solo admiten alcance global (`ck_scheduled_task_global_kind`, DLT-017).
- Configuración `spazia.scheduling.*`: `poll-enabled`, `poll-interval-ms`, `batch-size`, `retry-base-seconds`, `stale-minutes` y `min-period-minutes`.

## 8. Tareas del tablero (LOTE-F5-06, SPEC-029 R12 y R13)
El planificador no cambia de código en este lote; los dos manejadores viven en `operations` para no crear un ciclo entre ambos módulos (DPR-081).

| Tipo | Manejador | Qué hace | Cómo evita repetir |
|---|---|---|---|
| `maintenance_plan` | [`MaintenancePlanHandler`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/operations/internal/maintenance/MaintenancePlanHandler.java) | Una tarea por elemento vencido, con su prioridad y su lista, y adelanta `next_due` | Bloqueo del elemento y par único (`task_run_id`, `plan_item_id`) |
| `work_item_escalation` | [`EscalationHandler`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/operations/internal/escalation/EscalationHandler.java) | Aviso al responsable (o a los operadores del espacio) y, 24 h después [SUPUESTO], a los administradores | Marcas `reminded_at` y `escalated_at`; filas con `FOR UPDATE SKIP LOCKED` |

La tabla muestra que la ventana única del planificador no basta: cada manejador añade su propia protección contra la repetición. El escalamiento toma como referencia la hora programada de la ejecución, de modo que se prueba con reloj fijo, y procesa hasta 200 tareas por corrida.

## Preguntas de defensa
1. **¿Cómo se garantiza que una tarea corra una sola vez con varias réplicas?** La clave única de ventana (`uq_task_run_window`) y la reclamación con `FOR UPDATE SKIP LOCKED`: la réplica que pierde la carrera no abre ejecución. Ver `RunStore` y `SchedulerTest` (CP-13).
2. **¿Qué ocurre si el manejador falla?** Se registra el intento y `retry_at` con espera exponencial desde 60 s, hasta 3 reintentos. El manejador corre fuera del bloqueo para no sostener filas durante trabajo lento.
3. **¿Por qué el planificador no conoce las tareas?** Para no depender de los módulos que las implementan: cada uno registra su manejador por la SPI y el sentido de la dependencia se conserva (`scheduling` no importa a `reporting`).
4. **¿Qué pasa con un tipo sin manejador?** La ventana se marca omitida y el historial lo explica; no se pierde ni se reintenta en vano.
5. **¿Cuándo se anuncia el fin de una tarea?** Solo con estado definitivo y en la transacción que lo fija, para no avisar de fallos que un reintento aún puede resolver. Ver [`RunStore`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/scheduling/internal/RunStore.java) y [`TaskRunFinishedTest`](../../../backend/src/test/java/pe/edu/pucp/tesis/spazia/scheduling/internal/TaskRunFinishedTest.java).

Código: `backend/src/main/java/pe/edu/pucp/tesis/spazia/scheduling/`.

## F5 · Cimientos (LOTE-F5-01)
[`TaskType`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/scheduling/TaskType.java) y [`V202611291080`](../../../backend/src/main/resources/db/migration/scheduling/V202611291080__scheduling_f5_kinds.sql) amplían el catálogo con siete tipos: `waitlist_offers`, `no_show_release`, `reservation_series`, `newsletter`, `telegram_poll`, `anomaly_scan` y `work_item_escalation`. Solo `newsletter` es por espacio; los demás son de plataforma y admiten únicamente alcance global (DLT-017). El manejador de cada tipo vive en su módulo dueño.
