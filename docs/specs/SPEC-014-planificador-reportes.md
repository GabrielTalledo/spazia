# SPEC-014 · Planificador de tareas y reportes programados

| Campo | Valor |
|---|---|
| **Fase** | F3 |
| **Estado** | implementada |
| **FE** | FE-73 · FE-118 |
| **RF** | RF-16 · RF-18 |
| **RNF** | RNF-12 · RNF-22 |
| **D** | D-16 · D-22 |
| **INV** | INV-03 · INV-05 |
| **PV/CP** | CP-13 · CP-14 |
| **SD** | SD-09 (catálogo de tareas) |
| **Deltas activos** | DLT-017 · DLT-036 · DLT-037 |
| **Fuentes leídas íntegras** | contrato de LOTE-F3-02, OpenAPI 1.6.0 (etiquetas `scheduling` y `reporting`), migraciones de `scheduling` y `reporting` de F3 |

## 1. Requisitos

**Historias por rol.** Como `operator`, quiero programar reportes, boletines, avisos y órdenes de mis espacios y pedir un reporte PDF, Excel o CSV con las secciones que elija. Como `admin`, quiero además programar purgas, volcados, recálculos y avisos de certificados, y ver el historial de cualquier tarea.

- **R1.** Cuando vence una ventana, el sistema debe ejecutarla una sola vez aunque varias réplicas reclamen a la vez (lote de 10 cada 30 s, `FOR UPDATE SKIP LOCKED`, `uq_task_run_window`).
- **R2.** Cuando una ejecución falla, el sistema debe registrar en `task_run` el intento, el error y el reintento, con 3 reintentos y una espera de 60·2^(n−1) s. Una ejecución en curso por más de 15 min se da por interrumpida [SUPUESTO].
- **R3.** Cuando se programa una tarea, el sistema debe aceptar una expresión de cinco campos o una fecha fija futura, en la zona de la tarea (por omisión America/Lima), con una separación mínima de 5 min [SUPUESTO].
- **R4.** Cuando `operator` programa, el sistema debe limitarlo a `report`, `bulletin`, `notice` y `command` en sus espacios (403 en otro caso; DLT-017). Las rutas globales escriben solo con `admin` (DLT-036). Un espacio activo fuera de alcance da 403 y uno no visible, 404 (DLT-037).
- **R5.** Cuando se pide un reporte, el sistema debe responder 202 y generarlo en segundo plano con las secciones elegidas (resumen y metas, ambiente, ocupación, reservas, alertas y calidad del dato). Un valor ausente se muestra «sin dato» o queda vacío, nunca en cero (INV-03).
- **R6.** Cuando un reporte queda listo, el sistema debe marcarlo y publicar `ReportReady` en la misma transacción, antes de enviarlo. Debe haber un solo aviso por ventana programada aunque se reintente o se repita.
- **R7.** Cuando se descarga, el sistema debe firmar una URL de 15 min solo para personas con sesión y alcance: 401 sin sesión y 409 si aún no está listo.

**Criterios de aceptación.**
- R1 a R4: `SchedulerTest`. Dos motores concurrentes dejan una ejecución; una falla deja `attempt` y `retry_at`, y el reintento sube el intento; `operator` recibe 403 con una purga, 403 en un espacio ajeno y 404 si el espacio no existe.
- R5 a R7: `ReportApiTest`. La primera subida falla, el reintento avisa una vez y la repetición no avisa; el pedido devuelve 202 y la descarga da 409, luego 200 y luego 401.

**Fuera de alcance.**
- El envío del correo: el *listener* de `ReportReady` en `notification` crea la fila del outbox con `source_kind = 'report'`. Lo integra el orquestador.
- La vista web del planificador y de reportes (pista web del lote).
- Los manejadores de purga, volcado, certificados y particiones (sus módulos).

## 2. Diseño

- **Contratos.** No hay cambios en OpenAPI 1.6.0. Rutas: `/scheduled-tasks`, `/scheduled-tasks/{id}`, `/scheduled-tasks/{id}/runs`, `/spaces/{id}/scheduled-tasks[/{id}]`, `/spaces/{id}/reports` y `/spaces/{id}/reports/{id}/download`. Pregunta abierta: el contrato aún lista `operator` en las rutas globales y DLT-036 las deja solo para `admin`; hay que alinear el OpenAPI.
- **Módulos.**
  - `scheduling` (`internal`): `TaskEngine`, `TaskStore`, `RunStore`, `TaskRules`, `TaskSchedule` y `TaskController`. Su SPI es `ScheduledTaskHandler`. Dependencias: `shared`, `shared :: web`, `space`, `audit`.
  - `reporting` (`internal/reports`): `ReportService`, `ReportStore`, `ReportContent`, `ReportRenderer`, `ReportWorker`, `ReportTaskHandlers`, `ReportController` y `ReportStorageConfig`. Su API nueva es el evento `reporting.ReportReady`.
- **Datos y migraciones.** No hay migración nueva. Se usan `scheduled_task`, `task_run` (`uq_task_run_window`) y `report`, que tiene `sections`, `origin_kind` y `origin_id` (un reporte por `task_run`).
- **Eventos.** Publica `ReportReady(spaceId, reportId, kind, periodStart, periodEnd, format, origin, taskRunId, downloadPath)`, registrado por Spring Modulith en la misma transacción que marca el reporte listo. También publica `AuditRequested` (`report.requested`). La auditoría de las tareas pasa por `AuditTrail`.
- **Seguridad por rol y espacio.** La decisión la toma `SpaceAccessPolicy` en el servidor. El depósito de reportes es privado, con cifrado en reposo; se accede con las credenciales del rol de la instancia (RNF-12) y la descarga es prefirmada.
- **Observabilidad.** Cada falla de ejecución deja un registro WARN con la tarea, la ejecución y el intento. El historial de `task_run` se ve por la ruta de ejecuciones.

## 3. Tareas

| N.º | Tarea | Cubre | Prueba clave |
|---|---|---|---|
| T1 | Motor con reclamo por lotes, ventana única y reintentos | R1, R2 | `SchedulerTest.cp13TwoReplicasOneRun`, `failureRecordsRetry` |
| T2 | Reglas y rutas del planificador por rol | R3, R4 | `SchedulerTest.operatorLimits` |
| T3 | Contenido, PDF, Excel y CSV, depósito y cola | R5, R7 | `ReportApiTest.onDemandAndSignedDownload` |
| T4 | Tareas REPORT y BULLETIN con aviso único | R6 | `ReportApiTest.cp14OneNoticePerWindow` |

## 4. Verificación

- **Comandos.** `./mvnw -B -ntp verify` en `backend/` y `python -X utf8 scripts/ci/validate_contracts.py`.
- **Resultado esperado.** `BUILD SUCCESS` sin fallas y los contratos válidos.
- **Filas de evidencia previstas.** Una EV para CP-13 y otra para CP-14 en la compuerta de F3.
- **Capturas previstas.** Las de la vista web del planificador (pista web).

## 5. Antecedente en el prototipo

Ninguno. El prototipo programaba con temporizadores en memoria, sin ventana única entre réplicas; esa es la lección que se toma.

## 6. Riesgos

- Un reporte en curso cuya réplica cae queda `running`: no tiene marca de inicio y la cola reclama solo `queued`. Si es programado, el reintento del planificador lo regenera; si es a pedido, se pide de nuevo [SUPUESTO].
- La cola de reportes no tiene índice por `status`. Es aceptable con el volumen esperado (decenas al día, ESTIMADO).
- El boletín es semanal y en PDF, con resumen, ambiente y ocupación [SUPUESTO].
