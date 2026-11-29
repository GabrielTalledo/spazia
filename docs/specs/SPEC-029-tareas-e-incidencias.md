# SPEC-029 · Tablero de tareas, incidencias, listas de verificación, plan preventivo y escalamiento

| Campo | Valor |
|---|---|
| **Fase** | F5 (LOTE-F5-06; contratos en LOTE-F5-01) |
| **Estado** | borrador |
| **FE** | FE-15, FE-20, FE-21, FE-18, FE-19, FE-24 |
| **RF** | RF-25, RF-18 |
| **RNF** | RNF-19 |
| **D** | D-24, D-16, D-23 (no aplica: interno) |
| **INV** | INV-05 |
| **PV/CP** | CP-26 |
| **SD** | — |
| **Deltas activos** | DLT-004 (FE-15, 18, 19, 21, 24 en N4), DLT-017 (tablero: `operator` sus espacios, `admin` todos), DLT-019 (comentarios fechados con autor, historial de estados, prioridad), DLT-037 (403 y 404 por espacio) |
| **Fuentes leídas íntegras** | 02 §4.1 (RF-25), §5.10, §7.1 y §7.2 (filas de tablero e incidencias); 03 D-24, D-16; 04 §2 (RF-25 → CP-26) y Anexo 04-A (CP-26); DELTAS DLT-004, 017, 019, 037 |

Marcas: [SUPUESTO] valor decidido sin respaldo directo del diseño, configurable salvo que se diga.

## 1. Requisitos

**Historias por rol.**
- Como `operator`, quiero un tablero con tres columnas (por hacer, en curso, hecho) de las tareas de mis espacios, con responsable, fecha, prioridad, comentarios e historial, para organizar el trabajo del equipo.
- Como `operator`, quiero crear una tarea desde una alerta o una incidencia y ver el enlace en ambos lados, para no perder el origen.
- Como `user`, quiero reportar una incidencia del espacio (categoría y descripción) y ver su estado, para que alguien la atienda.
- Como `operator`, quiero listas de verificación en las tareas y que una tarea no se cierre con puntos pendientes.
- Como `admin`, quiero que las tareas preventivas aparezcan solas en su fecha y que las vencidas avisen al responsable y luego a mí.

**Requisitos (EARS).**
- **R1 (FE-15, RF-25, D-24).** El sistema debe mostrar las tareas de un espacio en tres columnas según `status` (`todo` «Por hacer», `in_progress` «En curso», `done` «Hecho»), con título, responsable, fecha límite, prioridad (`low`, `medium`, `high`) y marcas de origen (alerta, incidencia, plan preventivo); el orden dentro de cada columna es prioridad descendente y luego fecha límite ascendente [SUPUESTO: sin orden manual].
- **R2 (RF-25, DLT-017).** Cuando un `operator` crea, asigna, mueve o cierra una tarea, el sistema debe admitirlo solo en sus espacios asignados (en todos para `admin`), y el responsable debe ser una persona con rol `operator` asignada a ese espacio o un `admin`; si no, 422.
- **R3 (DLT-019).** Cuando cambian el estado, el responsable, la prioridad, la fecha límite o el título de una tarea, el sistema debe añadir una fila al historial de la tarea con autor, fecha y valores anterior y nuevo, y una fila en `audit_log` por `AuditTrail`.
- **R4 (DLT-019).** Cuando una persona con acceso a la tarea añade un comentario (1 a 1000 caracteres), el sistema debe guardarlo con autor y fecha y mostrarlo en orden cronológico; los comentarios no se editan ni se borran [SUPUESTO: preservan el historial].
- **R5 (FE-21).** Cuando un `operator` crea una tarea desde una alerta de su espacio, el sistema debe guardar el enlace de modo que la tarea muestre su alerta y la alerta muestre su tarea con su estado; si la alerta ya tiene una tarea abierta, responde 409 con la referencia de la existente [SUPUESTO: una tarea abierta por alerta].
- **R6 (FE-21, FE-20).** Cuando un `operator` crea una tarea desde una incidencia, el sistema debe enlazarlas en ambos sentidos y pasar la incidencia a `in_progress`; al cerrarse la tarea, la incidencia pasa a `resolved` salvo que el operador la haya cambiado antes.
- **R7 (FE-20).** Cuando una persona autenticada (`user`, `operator` o `admin`) reporta una incidencia en un espacio activo visible, el sistema debe aceptar solo categoría (`infrastructure`, `equipment`, `cleanliness`, `safety`, `other` [SUPUESTO]) y descripción (10 a 1000 caracteres), rechazar todo adjunto (no hay campo; `multipart` → 415) y avisar a los operadores asignados al espacio por el centro de notificaciones (y por correo según sus preferencias) mediante el evento `IncidentReported`.
- **R8 (FE-20, INV-05).** El sistema debe mostrar a quien reportó solo sus propias incidencias con su estado (`open`, `in_progress`, `resolved`, `dismissed`) y a los operadores las de sus espacios; quien reporta no ve datos de otras personas ni el nombre del operador.
- **R9 (FE-20, abuso).** Cuando un `user` supera 5 incidencias en el día civil de Lima [SUPUESTO], el sistema debe responder 429 con mensaje humano.
- **R10 (FE-19).** Cuando se pide pasar una tarea a `done` con algún punto de su lista sin marcar, el sistema debe responder 422 con la cantidad de puntos pendientes y no cambiar el estado; con la lista completa o sin lista, la cierra y fija `closed_at`.
- **R11 (FE-19).** El sistema debe permitir a `operator` y `admin` añadir (≤ 30 por tarea), renombrar, marcar, desmarcar y quitar puntos de la lista mientras la tarea no está en `done`; en `done` responde 409.
- **R12 (FE-18, D-16).** Cuando llega la fecha `next_due` de un elemento activo del plan preventivo, la tarea programada `maintenance_plan` debe crear exactamente una tarea `todo` con fecha límite `next_due`, la prioridad del elemento y su lista de verificación precargada, y avanzar `next_due` en `every_days`; un reintento de la misma ejecución no duplica la tarea (`uq_work_item_plan_run`).
- **R13 (FE-24).** Cuando una tarea no está en `done` y la fecha local del espacio supera su fecha límite, el sistema debe avisar una vez al responsable (o, sin responsable, a los operadores del espacio) y, si 24 h después [SUPUESTO] sigue sin cerrarse, avisar una vez a los administradores; cada aviso queda en el historial de la tarea.
- **R14 (DLT-037).** Cuando alguien pide un recurso de un espacio visible fuera de su ámbito, el sistema debe responder 403; cuando el espacio no es visible o la tarea, el comentario, el punto o la incidencia pertenece a otro espacio, 404.
- **R15 (FE-96).** La interfaz debe mostrar categorías, estados, prioridades y orígenes con rótulos en español y nombres de personas, nunca identificadores ni códigos.

**Criterios de aceptación (dado/cuando/entonces).**
- **R1, R2 (CP-26).** Dado un `operator` del espacio A, cuando crea una tarea, la asigna a otro operador de A y la mueve a «En curso», entonces aparece en esa columna con su responsable; cuando intenta asignarla a un operador solo de B, entonces 422.
- **R3, R4.** Dada una tarea que pasó por los tres estados con 2 comentarios, cuando se abre su ficha, entonces hay 3 filas de historial con autor y fecha y 2 comentarios en orden; en `audit_log` hay 3 filas de cambio.
- **R5 (CP-26).** Dada una alerta abierta del espacio A, cuando el operador crea una tarea desde ella, entonces la tarea muestra la alerta y `listAlertWorkItems` devuelve la tarea con su estado; una segunda creación desde la misma alerta responde 409.
- **R6, R7.** Dado un `user` que reporta «Luminaria rota en la losa» con categoría `infrastructure`, cuando el operador del espacio abre su centro de notificaciones, entonces ve la incidencia; cuando crea una tarea desde ella y la cierra, entonces el `user` ve la incidencia «Resuelta».
- **R7.** Dada una solicitud `multipart/form-data` con una imagen, cuando se reporta una incidencia, entonces 415 y 0 filas nuevas.
- **R8, R14.** Dado el `user` B, cuando pide la incidencia de A por su ruta, entonces 404; dado un `operator` de A, cuando pide las incidencias de B (visible), entonces 403.
- **R9.** Dadas 5 incidencias del mismo `user` hoy, cuando reporta la sexta, entonces 429.
- **R10, R11.** Dada una tarea con 3 puntos y 2 marcados, cuando se mueve a «Hecho», entonces 422 y sigue en su columna; al marcar el tercero, se cierra; dada una tarea cerrada, cuando se añade un punto, entonces 409.
- **R12.** Dado un elemento del plan con `next_due` = hoy y 2 puntos de lista, cuando corre la tarea programada dos veces (reintento), entonces hay 1 tarea con 2 puntos y `next_due` avanzó `every_days`.
- **R13.** Dado un reloj fijo y una tarea con fecha límite ayer, cuando corre el escalamiento, entonces 1 aviso al responsable; cuando corre de nuevo 23 h después, 0 avisos nuevos; a las 24 h, 1 aviso a cada `admin`; a las 48 h, 0 nuevos.
- **R15.** Dada la ficha de tarea y la de incidencia en la prueba de componente, cuando se renderizan, entonces no contienen UUID ni códigos de categoría o estado.

**Fuera de alcance.** Fotos o adjuntos en incidencias (02 §7.3, INV-07); clasificación automática de incidencias; orden manual por arrastre dentro de una columna; dependencias entre tareas; tiempos registrados; tareas sin espacio (todas pertenecen a uno).

## 2. Diseño

### 2.1 Contratos (CERRADOS)

En `spazia-api` **1.16.0** (aditivo; ver SPEC-028 §2.1 sobre la versión). `x-scope`: `own`, `space`, `global` como en SPEC-028 y **`visible`** (cualquier espacio activo visible para la persona; para `user`, los públicos). Toda operación lleva 400, 401, 403, 404 y 429 más los listados. Rutas bajo `/api/v1`.

| operationId | Método y ruta | x-roles · x-scope | Éxito | Además |
|---|---|---|---|---|
| `listWorkItems` (aditivo) | GET `/spaces/{space_id}/work-items` + filtros `assignee_id`, `priority`, `origin` (`manual`, `alert`, `incident`, `maintenance_plan`), `due_before`, `cursor`, `limit` ≤ 200 | operator, admin · space | 200 | — |
| `listBoardWorkItems` | GET `/work-items` (mismos filtros + `space_id` repetible, `mine` boolean) | operator, admin · space | 200 `WorkItemPage` | — |
| `getWorkItem` | GET `/spaces/{space_id}/work-items/{work_item_id}` | operator, admin · space | 200 `WorkItemDetail` | — |
| `createWorkItem` (aditivo) | POST `/spaces/{space_id}/work-items` (cuerpo `WorkItem` + `checks` opcional ≤ 30 rótulos) | operator, admin · space | 201 | 422 responsable inválido |
| `updateWorkItem` (aditivo) | PATCH `/spaces/{space_id}/work-items/{work_item_id}` | operator, admin · space | 200 | 409 tarea cerrada (solo se reabre con `status` ≠ `done`); 422 lista incompleta o responsable inválido |
| `listWorkItemComments` | GET `.../work-items/{work_item_id}/comments` | operator, admin · space | 200 `WorkItemCommentPage` | — |
| `createWorkItemComment` | POST `.../work-items/{work_item_id}/comments` {`body` 1–1000} | operator, admin · space | 201 `WorkItemComment` | — |
| `listWorkItemEvents` | GET `.../work-items/{work_item_id}/events` | operator, admin · space | 200 `WorkItemEventPage` | — |
| `listWorkItemChecks` | GET `.../work-items/{work_item_id}/checks` | operator, admin · space | 200 `WorkItemCheck[]` | — |
| `createWorkItemCheck` | POST `.../work-items/{work_item_id}/checks` {`label` 1–120} | operator, admin · space | 201 | 409 cerrada; 422 más de 30 |
| `updateWorkItemCheck` | PATCH `.../checks/{check_id}` {`label`?, `done`?} | operator, admin · space | 200 | 409 cerrada |
| `deleteWorkItemCheck` | DELETE `.../checks/{check_id}` | operator, admin · space | 204 | 409 cerrada |
| `listAlertWorkItems` | GET `/spaces/{space_id}/alerts/{alert_id}/work-items` | operator, admin · space | 200 `WorkItemLink[]` | — |
| `createWorkItemFromAlert` | POST `/spaces/{space_id}/alerts/{alert_id}/work-items` (cuerpo `WorkItem` sin `alert_id`; título por omisión desde la alerta) | operator, admin · space | 201 | 409 ya hay una abierta |
| `createIncident` | POST `/spaces/{space_id}/incidents` {`category`, `description`} solo `application/json` | user, operator, admin · visible | 201 `Incident` | 415 otro tipo de contenido |
| `listMyIncidents` | GET `/me/incidents` (`status`, `cursor`) | user, operator, admin · own | 200 `IncidentPage` | — |
| `listSpaceIncidents` | GET `/spaces/{space_id}/incidents` (`status`, `category`, `cursor`) | operator, admin · space | 200 `IncidentPage` | — |
| `getIncident` | GET `/spaces/{space_id}/incidents/{incident_id}` | quien la reportó (own) u operator, admin (space) | 200 `Incident` | 404 ajena |
| `updateIncident` | PATCH `/spaces/{space_id}/incidents/{incident_id}` {`status`, `resolution_note` ≤ 500} | operator, admin · space | 200 | 409 transición inválida |
| `createWorkItemFromIncident` | POST `/spaces/{space_id}/incidents/{incident_id}/work-items` | operator, admin · space | 201 | 409 ya hay una abierta o incidencia cerrada |
| `createSpaceMaintenancePlanItem`, `updateSpaceMaintenancePlanItem`, `createMaintenancePlanItem`, `updateMaintenancePlanItem` (aditivo) | rutas vigentes | sin cambio | sin cambio | cuerpo suma `priority` y `checks` (≤ 30 rótulos) opcionales |

**Esquemas.** `WorkItem` suma opcionales `space_id` (uuid, readOnly), `incident_id` (uuid o null), `asset_id` (uuid o null; SPEC-030), `origin` (readOnly, enum de arriba), `closed_at` (readOnly). `WorkItemDetail` = `WorkItem` + `assignee` {`app_user_id`, `display_name`} o null + `alert` {`alert_id`, `title`, `status`} o null + `incident` {`incident_id`, `category`, `status`} o null + `checks_total`, `checks_done` + `reminded_at`, `escalated_at` (readOnly). `WorkItemComment` {`comment_id`, `author` {`app_user_id`, `display_name`}, `body`, `created_at`}. `WorkItemEvent` {`event_id`, `kind` enum [`created`, `status_changed`, `assignee_changed`, `priority_changed`, `due_changed`, `title_changed`, `reminder_sent`, `escalated`, `linked_alert`, `linked_incident`], `actor` (o null si la plataforma), `from` y `to` cadenas ≤ 120 o null, `created_at`}. `WorkItemCheck` {`check_id`, `label`, `done`, `done_by` (o null), `done_at` (o null), `position`}. `WorkItemLink` {`work_item_id`, `title`, `status`}. El 409 de `createWorkItemFromAlert` y `createWorkItemFromIncident` (respuesta `WorkItemSourceConflict`) lleva, cuando ya hay una tarea abierta, la cabecera `Location` y la propiedad `work_item_id` de la existente en el cuerpo `Problem` (extensión de RFC 9457; `incident_closed` no las trae). Ambas operaciones declaran además 422 (responsable, activo o lista inválidos). `Incident` {`incident_id`, `space_id`, `category` enum, `description`, `status` enum, `created_at`, `updated_at`, `resolution_note` o null, `work_item` `WorkItemLink` o null; `reporter` {`display_name`} solo para operator y admin}. `Alert` suma opcional `work_items` (`WorkItemLink[]`, readOnly). Páginas con `items` y `next_cursor`.

**Transiciones de incidencia.** `open → in_progress | dismissed | resolved`; `in_progress → resolved | dismissed`; `resolved` y `dismissed` son finales (409).

**Eventos (internos, Spring Modulith).** `WorkItemAssigned` (`work_item_id`, `space_id`, `assignee_id`, `title`), `WorkItemOverdue` (`work_item_id`, `space_id`, `stage` ∈ {`reminder`, `escalation`}, `recipient_ids`, `title`, `due_on`), `IncidentReported` (`incident_id`, `space_id`, `category`). Los consume `notification` (centro de notificaciones y correo según preferencias, SPEC-026). Sin cambios en AsyncAPI.

### 2.2 Módulos y puertos
- **Conflicto con el plan, resuelto aquí.** El plan ubica el tablero en `scheduling` y el enlace en `alerting/internal/worklink`. Pero `docs/architecture/modules.md`, el modelo de datos (§9) y el código de F4 ponen `work_item` en **`operations`**, y `scheduling` solo depende de `shared`, `space` y `audit` (no puede leer alertas ni personas). Por eso: tablero, incidencias, listas y escalamiento van en `operations/internal/{board,incident,escalation}`; el plan preventivo sigue en `operations/internal/maintenance` (F4). `alerting` no puede depender de `operations` (este ya depende de aquél), así que el enlace lo sirve `operations` en `/spaces/{space_id}/alerts/{alert_id}/work-items`, y el campo `work_items` de `getAlert` lo completa la web con `listAlertWorkItems` [SUPUESTO; alternativa: un puerto `alerting.api` de lectura invertida, descartado por acoplar]. `alerting/internal/worklink` del plan no se crea.
- **Puerto publicado `operations.api.WorkItems`** (reemplaza `scheduling.api.WorkItems` del contrato del lote 01): `WorkItemRef create(NewWorkItem w, UUID actorId)`, `Preview preview(NewWorkItem w, UUID actorId)`, `Optional<WorkItemView> find(UUID spaceId, UUID workItemId)`. Lo usa el manejador `work_item` del asistente (SPEC-028) y `operations.api.Assets` (SPEC-030).
- `scheduling`: solo aporta las tareas programadas `maintenance_plan` (existente) y `work_item_escalation` (nueva, cada 15 min [SUPUESTO], `ScheduledTaskHandler` en `operations`).
- `notification`: escucha los tres eventos; sin dependencia nueva (ya depende de `operations`).

### 2.3 Datos y migraciones (`operations`, un archivo en LOTE-F5-01)
- `work_item` suma: `incident_id uuid NULL`, FK compuesta (`space_id`, `incident_id`) → `incident` (misma regla de espacio que `alert_id`); `asset_id uuid NULL` (FK compuesta (`space_id`, `asset_id`) → `asset`, SPEC-030); `reminded_at timestamptz NULL`, `escalated_at timestamptz NULL`; `ck_work_item_closed CHECK ((status = 'done') = (closed_at IS NOT NULL))` [validar contra datos de F4 antes; si hay filas `done` sin `closed_at`, la migración las completa con `updated_at`]; índices parciales `uq_work_item_open_alert (alert_id) WHERE alert_id IS NOT NULL AND status <> 'done'` y `uq_work_item_open_incident (incident_id) WHERE incident_id IS NOT NULL AND status <> 'done'`; `ix_work_item_overdue (due_on) WHERE status <> 'done' AND due_on IS NOT NULL`.
- **`work_item_comment`**: `comment_id uuid PK`, `work_item_id uuid NOT NULL FK work_item ON DELETE CASCADE`, `author_id uuid NOT NULL FK app_user`, `body text NOT NULL CHECK char_length 1–1000`, `created_at timestamptz NOT NULL DEFAULT now()`; índice (`work_item_id`, `created_at`).
- **`work_item_event`**: `event_id uuid PK`, `work_item_id uuid NOT NULL FK ON DELETE CASCADE`, `kind text NOT NULL CHECK IN (los 10 de §2.1)`, `actor_id uuid NULL FK app_user`, `from_value text CHECK char_length ≤ 120`, `to_value text CHECK char_length ≤ 120`, `created_at timestamptz NOT NULL DEFAULT now()`; índice (`work_item_id`, `created_at`). Es el historial visible al operador; `audit_log` conserva la traza de seguridad (el modelo de datos §9 anotó el historial solo en `audit_log`; la tabla propia evita exponer `audit_log` a operadores [SUPUESTO]).
- **`work_item_check`**: `check_id uuid PK`, `work_item_id uuid NOT NULL FK ON DELETE CASCADE`, `label text NOT NULL CHECK char_length 1–120`, `position smallint NOT NULL CHECK 0–29`, `done boolean NOT NULL DEFAULT false`, `done_by uuid NULL FK app_user`, `done_at timestamptz NULL`, `CHECK (done = (done_at IS NOT NULL))`, `UNIQUE (work_item_id, position)`.
- **`incident`**: `incident_id uuid PK`, `space_id uuid NOT NULL FK space`, `reporter_id uuid NOT NULL FK app_user`, `category text NOT NULL CHECK IN ('infrastructure','equipment','cleanliness','safety','other')`, `description text NOT NULL CHECK char_length 10–1000`, `status text NOT NULL DEFAULT 'open' CHECK IN ('open','in_progress','resolved','dismissed')`, `resolution_note text CHECK char_length ≤ 500`, `created_at`, `updated_at timestamptz NOT NULL DEFAULT now()`, `closed_at timestamptz NULL`, `CHECK ((status IN ('resolved','dismissed')) = (closed_at IS NOT NULL))`, `UNIQUE (space_id, incident_id)` (destino de la FK compuesta); índices (`space_id`, `status`, `created_at DESC`) y (`reporter_id`, `created_at DESC`). Sin columna de archivo ni de imagen.
- `maintenance_plan_item` suma `priority text NOT NULL DEFAULT 'medium' CHECK IN ('low','medium','high')` y `checklist jsonb NOT NULL DEFAULT '[]' CHECK (jsonb_typeof = 'array' AND jsonb_array_length ≤ 30)` (rótulos ≤ 120, validados en la aplicación).
- Retención [SUPUESTO]: incidencias cerradas, 2 años; sin datos personales en `description` más allá de lo que escriba la persona (aviso en el formulario: «No incluyas datos personales»). La purga programada borra la incidencia vencida y, en su tarea, quita el enlace y el texto de la descripción copiado del reporte (DPR-099); el resto de la descripción se conserva.

### 2.4 Seguridad por rol y espacio
`operator` solo en espacios asignados; `admin` en todos (DLT-017). `user`: solo crear incidencias y ver las propias; ninguna ruta de tareas (403 con espacio visible). Toda escritura revalida espacio y pertenencia del hijo (DLT-037). Las tareas creadas por la plataforma (plan, escalamiento) usan actor nulo en `work_item_event` y el actor de sistema en `audit_log`.

### 2.5 Observabilidad
Métricas `spazia_work_items_open{space}`, `spazia_work_items_overdue_total{stage}`, `spazia_incidents_total{category}`; la ejecución de `work_item_escalation` y `maintenance_plan` queda en el historial de tareas programadas (FE-118).

## 3. Tareas

| N.º | Tarea | Cubre | Prueba clave |
|---|---|---|---|
| T1 | Migración `operations` (tablas y columnas de §2.3) y puerto `operations.api.WorkItems` | R1–R13 | Flyway sobre la base de F4 sin error; `ModuleBoundariesTest` |
| T2 | Tablero: listar, crear, mover, asignar, cerrar, historial y auditoría | R1, R2, R3, R14 | CP-26 parte 1; 422 por responsable ajeno; 403 y 404 |
| T3 | Comentarios | R4 | orden cronológico; sin edición |
| T4 | Listas de verificación y cierre condicionado | R10, R11 | 422 con lista incompleta; 409 en cerrada |
| T5 | Enlace con alertas | R5 | CP-26 parte 2; 409 segunda tarea abierta |
| T6 | Incidencias: alta, listas, estados, evento y cuota | R6, R7, R8, R9 | 415 con imagen; 404 ajena; 429 sexta |
| T7 | Plan preventivo con prioridad y lista precargada | R12 | reintento sin duplicado |
| T8 | Escalamiento por tarea programada | R13 | reloj fijo: 1 aviso, luego 1 por `admin`, luego 0 |
| T9 | Web: tablero de tres columnas, ficha, incidencias (formulario del usuario y bandeja del operador) | R15 | componente sin identificadores; axe sin violaciones; e2e del flujo alerta → tarea → cierre |

## 4. Verificación
- **Comandos.** `./mvnw -B -ntp verify`; `python -X utf8 contracts/harness/run.py`; `npm run lint && npm test && npm run e2e`; `sh scripts/smoke --docker`.
- **Resultado esperado.** Todo en verde; ningún cambio no aditivo según `api_extra_checks.py`.
- **Filas de evidencia previstas.** EV de CP-26 (tablero y enlace con alertas en prod), EV de FE-20 (incidencia que llega al operador), EV de FE-24 (escalamiento con reloj fijo, local). Números en LOTE-F5-08.
- **Capturas previstas.** FIG del tablero (`operator`, 1280 px), del formulario de incidencia (`user`, 390 px) y de la ficha con lista y comentarios.

## 5. Antecedente en el prototipo
El MVP no tuvo tablero ni incidencias (consultado con `consulta-mvp`: sin vistas equivalentes en `feat/panel-moderno`); la vista se arma con las primitivas importadas en el lote 01 (`Card`, `StatusPill`, `Sheet`, `Checkbox`, `Textarea`, `Tabs`). Del MVP queda la lección de no mostrar códigos de estado: aquí los rótulos salen de `i18n/es/board.ts`.

## 6. Riesgos
- **Ubicación del módulo.** Si el orquestador prefiere `scheduling` como en el plan, habría que ampliar sus dependencias a `alerting`, `identity` y `notification`, lo que rompe la regla de D-16 (planificador ligero) y crea ciclos; se recomienda `operations`.
- **Margen de escalamiento (24 h), categorías y cuota de incidencias.** [SUPUESTO], configurables por `admin` en una fase posterior; hoy constantes de configuración.
- **Historial propio frente a `audit_log`.** Duplica la traza; se acepta porque `audit_log` no se expone a operadores.
- **Datos de F4.** `ck_work_item_closed` exige revisar filas previas; la migración lo resuelve de forma idempotente.
