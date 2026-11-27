# Módulo `scheduling`

**Estado.** F3: planificador implementado (SPEC-014, LOTE-F3-02).

## 1. Responsabilidad
Programa tareas periódicas o de fecha fija por espacio o globales y las ejecuta una sola vez por ventana aunque haya varias réplicas. Fuente: 06 §3, D-16, SD-09, FE-118. Qué no hace: no implementa las tareas. Cada módulo dueño aporta su `ScheduledTaskHandler`. Registrados hoy: REPORT, BULLETIN y RECALC (`reporting`), COMMAND (`devices`), PURGE y PARTITION_MAINTENANCE (`operations`). NOTICE, MAINTENANCE_PLAN, DUMP, CERT_EXPIRY y DAILY_OPS_REPORT existen en el catálogo y el contrato, pero aún no tienen manejador: su ejecución queda en estado omitido con el mensaje «No hay un manejador registrado para este tipo de tarea» (`TaskEngine`), sin error ni reintento.

## 2. API
- SPI pública: `ScheduledTaskHandler` (`type()` y `run(TaskContext)`) y el catálogo `TaskType`. Una excepción del manejador programa el reintento.
- Rutas REST (OpenAPI 1.6.0):
  - `GET|POST /scheduled-tasks` y `PATCH /scheduled-tasks/{id}`: escritura solo de `admin`. `operator` lee con `space_id`.
  - `GET /scheduled-tasks/{id}/runs`: historial.
  - `GET|POST /spaces/{id}/scheduled-tasks` y `PATCH /spaces/{id}/scheduled-tasks/{id}`: `operator` solo con `report`, `bulletin`, `notice` y `command`.
- Dependencias permitidas: `shared`, `shared :: web`, `space`, `audit`.

## 3. Tablas
- `scheduled_task`: expresión de cinco campos o `run_at`, zona horaria y `next_run_at`.
- `task_run`: una fila por ventana con `uq_task_run_window`, estado, intento, error y `retry_at`.

## 4. Eventos
No publica eventos. Audita altas y cambios con `AuditTrail` (`scheduled_task.created` y `scheduled_task.updated`).

## 5. Invariantes que protege
- Una ventana, una ejecución: la transacción corta reclama con `FOR UPDATE SKIP LOCKED`, abre la ejecución con `ON CONFLICT DO NOTHING` y avanza `next_run_at`. El manejador corre fuera del bloqueo.
- Hay 3 reintentos con espera exponencial desde 60 s. Una ejecución en curso por más de 15 min pasa a fallida con reintento.

## 6. Pruebas
- `SchedulerTest`:
  - CP-13: dos motores concurrentes dejan una ejecución.
  - Una falla deja el intento y `retry_at`, y el reintento sube el intento.
  - `operator` recibe 403 con una purga o en un espacio ajeno, y 404 si el espacio no existe.
- `ModuleBoundariesTest` (CP-03).

## 7. Decisiones
- D-02, D-16, RNF-22, DLT-017, DLT-036 y DLT-037.
- Los tipos de plataforma (`PURGE`, `DUMP`, `CERT_EXPIRY`, `PARTITION_MAINTENANCE`, `DAILY_OPS_REPORT`) solo admiten alcance global (`ck_scheduled_task_global_kind`, DLT-017).
- Configuración `spazia.scheduling.*`: `poll-enabled`, `poll-interval-ms`, `batch-size`, `retry-base-seconds`, `stale-minutes` y `min-period-minutes`.

## Preguntas de defensa
1. **¿Cómo se garantiza que una tarea corra una sola vez con varias réplicas?** La clave única de ventana (`uq_task_run_window`) y la reclamación con `FOR UPDATE SKIP LOCKED`: la réplica que pierde la carrera no abre ejecución. Ver `RunStore` y `SchedulerTest` (CP-13).
2. **¿Qué ocurre si el manejador falla?** Se registra el intento y `retry_at` con espera exponencial desde 60 s, hasta 3 reintentos. El manejador corre fuera del bloqueo para no sostener filas durante trabajo lento.
3. **¿Por qué el planificador no conoce las tareas?** Para no depender de los módulos que las implementan: cada uno registra su manejador por la SPI y el sentido de la dependencia se conserva (`scheduling` no importa a `reporting`).
4. **¿Qué pasa con un tipo sin manejador?** La ventana se marca omitida y el historial lo explica; no se pierde ni se reintenta en vano.

Código: `backend/src/main/java/pe/edu/pucp/tesis/spazia/scheduling/`.