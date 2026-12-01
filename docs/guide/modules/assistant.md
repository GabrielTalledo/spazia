# Módulo `assistant`

**Estado.** Implementado en F4 (LOTE-F4-02, SPEC-019): chat por rol con herramientas, barreras en capas, cuotas y presupuestos atómicos, tope por espacio, interruptores y modo sin IA con consultas guiadas.

## 1. Responsabilidad
Conversaciones, herramientas y cuotas del asistente (FE-74, FE-84, FE-85; D-10, D-11). Las herramientas llaman a consultas públicas de cada módulo dueño (`*/api/query/*`) con la identidad y el alcance de quien pregunta; nunca generan SQL ni leen tablas ajenas. El modelo entra por el puerto `ModelPort`. Qué no hace: no ejecuta acciones por sí mismo (T-20 solo redacta un borrador; desde F5, T-21 a T-24 solo proponen y ejecuta la persona que confirma; ver § F5) ni guarda el texto de preguntas o respuestas fuera de la conversación.

## 2. API
- Pública (paquete base): `AiSpendThresholdReached` (aviso del 80 % del tope de un espacio, una vez por mes) y `AiSpendQuery` (gasto del mes, SPEC-020).
- REST (`contracts/openapi/spazia-api.openapi.yaml`, etiqueta `assistant`): conversaciones (`/api/v1/assistant/conversations`; mensajes por POST con respuesta SSE), `GET /assistant/quota`, consultas guiadas (`/assistant/guided-queries`), configuración (`/assistant/settings`, con TOTP) y tope por espacio (`/spaces/{space_id}/ai-budget`). Los interruptores (`/feature-switches`) viven en `identity/internal/switches`.
- Paquetes internos: `chat` (controlador SSE y bucle de 3 pasos × 4 llamadas), `tools` (catálogo `tools.v1.json` igual al contrato; ejecutor con autorización en cada llamada y `result_id` ligado a persona y conversación), `guard` (filtro previo, tasa, texto libre delimitado, truncado y enmascarado), `verify` (verificador de cifras), `budget` (reserva atómica, confirmación, liberación, barredor y aviso del 80 %), `model` (`ModelPort` y `ModelGateway` con cortacircuito; `ScriptedModelPort` solo en los perfiles `test` y `local`, DPR-036), `guided`, `settings`, `narration` (implementa `reporting.ReportNarrator`) y `admin` (panel de IA). El adaptador real `HttpModelAdapter` vive fuera de `internal`, en `assistant/adapter`, con el cliente HTTP del JDK y parámetros del almacén SSM.
- Configuración: `spazia.assistant.*` en `application.yml` (`provider` = `none` | `http` | `scripted`; tiempo de espera, circuito, precios, tasas, truncado).

## 3. Tablas
`ai_settings`, `ai_conversation`, `ai_message`, `ai_question`, `ai_call`, `ai_tool_result`, `ai_user_quota`, `ai_space_budget`, `ai_space_cap`, `ai_platform_budget`, `ai_block_event` y `ai_response_cache` (la usa SPEC-020). Migraciones en `db/migration/assistant/`; purgas con `pg_cron` (minutos 18 a 24): conversaciones a los 30 días y metadatos a los 90.

## 4. Eventos
Publica `AiSpendThresholdReached` (lo consume `notification`) y `AuditRequested` (`assistant.settings_changed`, `assistant.space_cap_changed`, `assistant.conversation_deleted`). Consulta `identity.FeatureSwitches` (`ai`, `ai_assistant`; caché de 5 s por réplica).

## 5. Invariantes
- INV-05: autorización del usuario en cada herramienta; espacio invisible → 404 y visible fuera del ámbito → 403 (DLT-037); conversaciones y resultados solo de su dueño.
- INV-09: cifras verificadas contra los resultados del turno; sin proveedor o con el interruptor apagado, modo sin IA y el resto de la plataforma igual.
- INV-15: cuota de `user` en un contador propio (borrar la conversación no la devuelve, X-22); presupuestos por rol, tope por espacio y de plataforma reservados en una sola transacción.

## 6. Pruebas
`AssistantFlowTest` (cuota tras borrar, concurrencia sobre el tope, herramienta ajena al rol, fallo del proveedor e interruptor), `AssistantScopeTest` (alcance por espacio y `result_id`, filtro previo, límite de pasos y registros sin texto, aviso del 80 %, interruptores con TOTP, 404 a `admin`), `NoAiModeTest` (CP-36 en local), `HttpModelAdapterTest` (5xx, tiempo agotado, circuito, DPR-036), `GuardLayersTest`, `FigureVerifierTest` y `ToolCatalogContractTest` (catálogo = contrato); `RenderChartTest` (FE-110: cada fila de proyecciones, `result_not_found`, `not_chartable`, `chart_type_not_supported`, `incompatible_results` y gráfico de la consulta guiada) y `NarrationVerifierTest` (cifras marcadas, DLT-019).

**Gráficos (FE-110, SPEC-020 R1-R2).** `render_chart` arma el `ChartSpec` en `tools/ChartCatalog` con el catálogo `assistant/charts/projections.v1.json` (tipos, eje, unidad y textos) y la proyección fija de `tools/Charts`, y lo valida contra `contracts/schemas/chart-spec.v1.schema.json`. Las herramientas guardan bajo `chart_data` lo que solo sirve para graficar (serie horaria de T-08, mapa de calor de T-11, zona de los indicadores); eso no llega al modelo ni a la interfaz. Fronteras: `ModuleBoundariesTest` (CP-03).

## 7. Decisiones
D-10, D-11, D-09 (TOTP), D-25; DPR-036; DLT-037; SPEC-019. Dependencias: `docs/architecture/c4-components.md`.

## F4 · Narración, panel de IA y costos (LOTE-F4-03, SPEC-020)
- **Dependencias reales** (`@ApplicationModule`): `shared`, `space`, `audit`, `identity` (interruptores), `scheduling` y, para las herramientas, las interfaces con nombre `* :: query` de `occupancy`, `booking`, `alerting`, `reporting`, `devices`, `recommendation` e `identity`. Ningún módulo depende de `assistant` salvo por su API pública (`AiSpendQuery`, `AiSpendThresholdReached`) y por la SPI `ReportNarrator`, que define `reporting`.
- **Narración** ([`NarrationService`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/assistant/internal/narration/NarrationService.java)): sirve al resumen de reportes y al parte diario. Orden fijo: interruptor (`ai_report_summary` o `ai_daily_ops`), caché por contenido (`ai_response_cache`), reserva de presupuesto, una sola llamada sin herramientas, marcado de cifras contra los hechos (`FigureChecker`) y liquidación del costo. La caché va antes de la reserva para que un acierto no cobre; un fallo del proveedor libera la reserva.
- **Panel de IA** (FE-116, [`AiAdminController`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/assistant/internal/admin/AiAdminController.java)): `GET /api/v1/assistant/usage`, `/assistant/calls` y `/assistant/blocks`, solo `admin` (403 a los demás). Muestra uso, costo, aciertos de caché y bloqueos por capa con solo metadatos; nunca texto de preguntas ni respuestas (`AiUsageNoContentTest`).
- **Costos**: `JdbcAiBudget` implementa `AiSpendQuery` (gasto confirmado y reservado del mes, por espacio), que consume el panel de costos de `operations` (`CostService`).
- **Modo sin IA**: `GuidedQueryController` ejecuta las mismas herramientas autorizadas sin modelo ni cuota (INV-09); `NoAiModeTest` lo ejerce.

## F4 · Barreras, caché, resiliencia y herramientas T-17 y T-20 (LOTE-F4-08, CAMBIO-008)
```mermaid
flowchart LR
  Q[Pregunta] --> N["1 TextNormalizer + Prefilter<br/>(patrones v2)"]
  N --> C["2 IntentClassifier<br/>(falla cerrada)"]
  C --> K{ResponseCache}
  K -- acierto tras reconsultar --> S
  K -- fallo --> L["ChatLoop: herramientas<br/>+ ToolDataGuard"]
  L --> S["AnswerScreen: OutputValidator,<br/>enmascarado, FigureVerifier"]
  S --> T[TurnClose: guarda, liquida, metadatos]
```
El diagrama muestra el orden de las barreras de un turno: nada llega a la persona sin pasar por la validación de salida y el verificador de cifras.

- **Barreras** (`guard/`, SPEC-019 R3): `TextNormalizer` quita invisibles, pliega Unicode, homoglifos, tildes y *leetspeak* y decodifica tramos base64 o hexadecimales antes de los patrones (`injection-patterns.v2.txt`); `IntentClassifier` pide al modelo una clasificación corta (`in_scope`, `out_of_scope`, `unsafe`, `injection`) con `guard.v2.md` (pedir reservar, cancelar una reserva o cerrar es `in_scope`: propuestas con confirmación, DLT-047) y, ante una salida fuera de esquema, no responde; `ToolDataGuard` reemplaza por un aviso neutro el texto de una herramienta que contenga instrucciones (inyección indirecta, LLM01); `OutputValidator` bloquea el código de control de `SystemPrompt` (aleatorio por arranque, revela una fuga del *prompt*), secretos, trazas y marcado ejecutable. `GuardLog` registra capa, motivo, huella SHA-256 y longitud, nunca el texto.
- **Memoria y caché** (`chat/`): `ChatMemory` envía completas las últimas 3 interacciones y resume las anteriores sin llamar al modelo; `ResponseCache` guarda respuestas 5 min por rol, espacio, día de Lima, versión y huella del *prompt* y del catálogo de herramientas y pregunta normalizada, y antes de reutilizar una vuelve a ejecutar sus consultas con la autorización de quien pregunta: si los datos cambiaron, no hay acierto. `MessagesBody` marca hasta 3 puntos de caché del *prompt* (prefijo, historial y último mensaje).
- **Resiliencia** (`ModelGateway`, `HttpModelAdapter`, SPEC-019 R10): hasta 3 intentos con espera exponencial que respeta `retry-after` (tope 15 s) dentro de 45 s; los errores del cliente no se reintentan ni abren el circuito; una credencial rechazada (401, 403) deja el proveedor no disponible 5 min; el estado semiabierto admite una sola sonda. `TokenEstimator` estima la entrada a 3,3 caracteres por *token* (ESTIMADO) y solo pide el conteo exacto cerca del tope.
- **Costo y trazas**: `CallRecorder` registra *tokens* con caché leída y escrita, el identificador de petición del proveedor y los parámetros efectivos.
- **Herramientas** (`tools.v2.json`, SPEC-019 R1): `operator` y `admin` disponen ahora de T-17 (lee `reporting.api.Anomalies`: anomalías por reglas y estadística robusta, cada una con su regla y valor de referencia; umbrales [SUPUESTO]; el motor vive en `reporting/internal/anomaly` desde F5-05) y T-20 (`AnnouncementDraft`: borrador de aviso por plantilla que nunca se publica ni envía, `sent = false`; toma el nombre del espacio de `SpaceDirectory.name`). T-21 se ofrece desde F5-05 (propuestas que confirma una persona; ver la sección de F5).
- **Cuota sin preguntas** (R9, CP-33): `GET /assistant/quota` informa `mode = no_ai` con `reason = quota_exhausted` (`user`) o `budget_exhausted` (`operator`, `admin`); el envío sigue respondiendo 429.
- **Consumo en CSV** (FE-116, OpenAPI 1.15.0): `GET /assistant/calls` con `Accept: text/csv` entrega todas las filas filtradas (`AiCallsCsv`), en español, sin identificadores ni texto y con las celdas que empiezan por `=`, `+`, `-` o `@` neutralizadas; más de 10 000 filas responde 422.
- **Narración de reportes**: `InsightParser` filtra sin modelo los hallazgos, conclusiones y recomendaciones que devuelve la narración (ver [`reporting.md`](reporting.md)).
- **Tablas** (`V202611281900__assistant_guard_trace`): `ai_call` suma `provider_request_id` y `effective_params`; `ai_block_event`, `content_sha256` y `content_length`; `ai_response_cache` admite la función `assistant`. Configuración nueva en `spazia.assistant.*`: `prompt-version`, `injection-patterns-version`, `history-turns`, `response-cache.ttl`, `intent`, `retry`, `credential-cooldown` y `model`.
- **Pruebas**: `AssistantParityTest` (caché, clasificador, validación de salida y trazas), `ChatMemoryTest`, `ModelResilienceTest`, `PromptResourcesTest`, `ToolCatalogV2Test`, `AdvisoryToolsTest` (T-17 y T-20), además de `GuardLayersTest`, `HttpModelAdapterTest` y `AiUsageNoContentTest` ampliadas.

## F4 · Rechazo por rol, clave de caché y cifras derivadas (LOTE-F4-08, commits 1e97d67 y ff7248f)
- **Rechazo por rol** (INV-05): el mensaje del turno lleva el rol fijado por la sesión (`ChatLoop.roleLabel`). `system.v2.md` indica al modelo empezar con la marca `[sin_permiso]` cuando una persona usuaria pide algo reservado a operación o un espacio ajeno; [`AnswerScreen`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/assistant/internal/chat/AnswerScreen.java) convierte esa marca en un rechazo fijo, sin cifras, con resultado `unauthorized` (capa `authorization`, motivo `role_not_permitted`), y `ChatMemory` no lo reenvía como historial. Una pregunta mixta recibe lo permitido y una frase sin marca.
- **Clave de caché**: la etiqueta del *prompt* combina versión, huella SHA-256 de la plantilla (`SystemPrompt.digest`, sin el código de control aleatorio) y huella del catálogo publicado (`ToolCatalog.digest`); editar las instrucciones o las descripciones invalida lo guardado. La normalización de la pregunta (`FreeText`) conserva los signos de comparación y de signo («UV > 8» no equivale a «UV 8»).
- **Elección de herramientas** (`system.v2.md`): primero las herramientas y luego el texto; «¿conviene…?» usa `best_time_window` o `hourly_profile` con disponibilidad y eventos; «resume la semana» reúne indicador, alertas, reservas y calidad del dato en un paso; anomalías, intervalos y resúmenes van a `find_anomalies`, `find_intervals` y `summarize_variable`. Planificar y resumir son preguntas válidas.
- **Cifras derivadas** ([`FigureSources`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/assistant/internal/verify/FigureSources.java)): el verificador admite, además de las cifras literales de los resultados, redondeos (tres modos), proporciones como porcentaje, diferencias y participaciones entre cifras hermanas (máximo 12 para no debilitar INV-09), horas de 12 h, fin de franja, percentiles nombrados, duraciones y días de un rango. `FigureVerifier` acepta separadores de miles y separa frases también por punto y coma. Una cifra fuera de estas reglas se sigue omitiendo.
- **Pruebas**: `RoleRefusalTest` (marca → rechazo sin cifras, rol en el turno, signos en la clave, huella independiente del código de control), `AssistantFlowTest` ampliada y `FigureVerifierTest` ampliada (derivadas y redondeos). Evidencia: EV-093.
- **Instrucciones vigentes** (`system.v3.md`, con el catálogo `tools.v2.json`): describen las acciones que la persona confirma y piden no escribir antes de las herramientas. El mensaje del turno no lleva el identificador del espacio (lo pone la plataforma); el verificador admite además el último día de un rango con fin excluido a las 00:00 de Lima; `ModelGateway` repite una vez la llamada de chat cortada antes de la primera herramienta (SPEC-019 R11).

## Preguntas de defensa
1. **¿Cómo se impide que dos preguntas simultáneas superen un tope?** Cada reserva es una sola transacción de UPSERT condicionales sobre cuota, presupuesto del espacio y de plataforma; si alguno no cabe, no se reserva nada. Ver [`JdbcAiBudget`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/assistant/internal/budget/JdbcAiBudget.java) y `AssistantFlowTest`.
2. **¿Puede el modelo leer datos que la persona no ve?** No: el modelo solo pide herramientas; `ToolExecutor` vuelve a autorizar cada llamada con la identidad de quien pregunta y usa las consultas públicas del módulo dueño (`AssistantScopeTest`).
3. **¿Qué pasa si el modelo inventa una cifra?** El verificador la compara con los resultados del turno (chat) o con los hechos (narración); en la narración un párrafo con una cifra sin respaldo no se publica (`NarrationVerifierTest`, `FigureVerifierTest`).
4. **¿Por qué la caché de narración va antes de la reserva?** Para que un resultado ya pagado no vuelva a cobrar presupuesto; la clave combina la función, el modelo, la versión del *prompt* y el hash de los hechos, así que cambiar cualquiera de ellos fuerza una narración nueva.
5. **¿Puede la caché del chat entregar a una persona datos de otra?** No: antes de reutilizar una respuesta se vuelven a ejecutar sus consultas con la autorización de quien pregunta, y solo hay acierto si la huella de los datos coincide. Ver [`ResponseCache`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/assistant/internal/chat/ResponseCache.java) y `AssistantParityTest`.
6. **¿Qué pasa si el clasificador de intención devuelve algo inesperado?** Falla cerrado: la pregunta no se responde. Ver [`IntentClassifier`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/assistant/internal/guard/IntentClassifier.java).
7. **¿Por qué la clave de la caché incluye huellas del *prompt* y del catálogo?** Porque una respuesta guardada con instrucciones o descripciones anteriores podría contradecir las vigentes; la huella cambia con cualquier edición sin depender de que alguien suba la versión. Ver [`ChatLoop`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/assistant/internal/chat/ChatLoop.java) y `RoleRefusalTest`.
8. **¿Admitir cifras derivadas no abre la puerta a inventar números?** Solo entran formas calculables desde los resultados del turno con reglas cerradas (redondeo, porcentaje, diferencia entre hermanas, horas, duraciones); el límite de 12 hermanas evita cubrir casi cualquier número pequeño. Ver [`FigureSources`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/assistant/internal/verify/FigureSources.java) y `FigureVerifierTest`.

## F5 · Acciones propuestas con confirmación y borradores de aviso (LOTE-F5-05, SPEC-028 R9 a R22, DLT-047)
**Idea central (INV-09).** El asistente nunca ejecuta: sus herramientas de escritura solo dejan una propuesta `pending` en `ai_proposed_action`, y el efecto ocurre únicamente cuando la misma persona pulsa «Confirmar» en la interfaz. El catálogo del modelo no tiene herramienta para confirmar, y un texto «confirmado» escrito por el modelo o por la persona en el chat no ejecuta nada.

- **Herramientas que proponen** (`actions/ActionTools`, `actions.v1.json`, catálogo por rol, INV-05):
  - T-21 `propose_action`, para `operator` y `admin`: un aviso (`create_notice`), una tarea del tablero (`create_work_item`) o un mensaje en las pantallas de los nodos (`send_display_message`). `create_closure` queda en desuso y se desvía a T-24 (DPR-076).
  - T-22 `propose_reservation` y T-23 `propose_reservation_cancellation` (`user` solo sobre sus reservas; personal, también de terceros con motivo) y T-24 `propose_space_closure` (solo `operator` y `admin`).
- **Proponer** ([`ProposalService`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/assistant/internal/actions/ProposalService.java)): revalida rol y espacio, pide al manejador del módulo dueño una validación previa que no escribe nada, aplica la cuota de pendientes y guarda la propuesta con parámetros canónicos (claves ordenadas, horas en UTC), su huella `params_hash` y `expires_at`. La tarjeta muestra un resumen en español armado por el servidor (`ProposalViews`), sin identificadores ni códigos.
- **Confirmar** ([`ProposalDecisions`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/assistant/internal/actions/ProposalDecisions.java), `POST /api/v1/assistant/proposed-actions/{action_id}/confirm`): en una sola transacción bloquea la fila (`SELECT … FOR UPDATE`), la relee y revalida vigencia, cuota diaria, huella, rol vigente de la sesión y ámbito; luego ejecuta con la identidad de quien confirma dentro de un punto de guardado (`PROPAGATION_NESTED`). Si el dominio rechaza (por ejemplo, franja tomada), se deshace solo el punto de guardado y la propuesta queda `failed` con un mensaje humano y sin efecto parcial.
- **Efecto único.** Repetir la confirmación devuelve el mismo resultado sin volver a ejecutar: con 20 confirmaciones concurrentes, el bloqueo de fila deja pasar una y las demás leen `confirmed`. Acción ajena → 404 (las propuestas de otra persona no existen para nadie más); fuera de ámbito o rol cambiado → 403 y `failed`; vencida, descartada o fallida → 409.
- **Ejecutores del T-21** (cada uno en su módulo dueño, con sus propias reglas y autorización, implementando `assistant.api.ProposedActionHandler`): aviso en `notification` ([`NoticeActionHandler`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/notification/internal/NoticeActionHandler.java): publica por la única puerta de publicación, con su aprobación por audiencia, o deja el borrador con una tarea `notice` a la hora pedida); tarea en `operations` (`WorkItemActionHandler`, por `operations.api.WorkItems`); mensaje de pantalla por el puerto nuevo `devices.api.DisplayMessages` (`DisplayMessagesPort`), que emite la orden al nodo solo después de confirmarse la transacción. Reserva, cancelación y cierre usan `booking.ReservationCommands` y `booking.ClosureCommands`, con la misma exclusión de solapes que la API normal (INV-04).
- **Dependencias declaradas (F5):** `assistant/package-info.java` suma `reporting :: api` (T-17 lee `Anomalies`) y `devices :: api` (`DisplayMessages`); `notification` y `operations` declaran `assistant :: api` para implementar `ProposedActionHandler` y `NoticeDrafts` ([modules.md §3](../../architecture/modules.md)).
- **Decisión:** los manejadores de reserva, cancelación y cierre viven en `assistant/internal/actions` y no en `booking`. Motivo: `booking` no puede depender de `assistant` sin formar un ciclo; llaman solo a los puertos públicos de `booking`.
- **Retención en el turno** (CP-44, LLM01): en cuanto un resultado de herramienta trae texto libre de terceros, T-20 a T-24 (`ProposalPort.HELD`) se retiran del turno, para que una instrucción escondida en un aviso o un comentario no termine en una propuesta.
- **Cuotas y vencimiento** (INV-15, columnas de `ai_settings`): 3 pendientes por persona, 5 confirmaciones diarias para `user` y 20 para el personal, vida de 10 min [SUPUESTO todos, ajustables por configuración]. Pasar la cuota → 429 `proposal_quota`. Con el interruptor del asistente apagado, toda pendiente pasa a `expired`. Cada decisión deja exactamente una fila de auditoría con actor, tipo, espacio y resultado, sin texto de la conversación.
- **Borrador desde el formulario de avisos** (FE-114, `POST /api/v1/spaces/{space_id}/assistant/drafts`, `chat/AssistantDraftController` y `DraftWriter`): con la IA disponible el modelo redacta el cuerpo a partir del hecho; apagada, sin presupuesto o sin respuesta del proveedor, se usa una plantilla fija. En ambos casos solo se guarda un aviso en `draft` con origen `assistant` por el SPI `assistant.api.NoticeDrafts`, que implementa `notification` (`AssistantNoticeDrafts`): no publica, no planifica entregas y no crea filas en `notification`. Admite 30 escrituras por minuto y persona (DLT-028): `DraftRateLimit` cuenta en `rate_bucket` con un único UPSERT por ventana fija, de modo que dos réplicas nunca aceptan más que el límite; al pasarlo, 429 con `Retry-After`.
- **Decisión:** la dirección del SPI de borradores es «el asistente redacta y `notification` guarda» (`NoticeDrafts` en `assistant.api`, implementado por `notification`). Motivo: así `assistant` no escribe en tablas ajenas y `notification` conserva la única puerta de publicación.
- **Decisión:** si la primera confirmación termina en `failed` por una franja ocupada, la respuesta es 200 con el estado, el código y el mensaje. Motivo: la SPEC no fija el código HTTP, y la decisión sí se tomó (la propuesta cambió de estado).
- **Defecto corregido:** el validador de esquemas (`tools/SchemaCheck`) rechazaba toda clave de un objeto sin `properties`, de modo que cualquier T-21 devolvía `invalid_input`; ahora acepta el objeto libre `params` y su forma la validan `ActionTools` y el manejador. Sin cambio de contrato.
- **Tabla** (`assistant/V202611291060`, LOTE-F5-01): `ai_proposed_action` (estados `pending`, `confirmed`, `rejected`, `expired`, `failed`; `params` ≤ 4096 bytes; `decided_at` nulo si y solo si está pendiente) y columnas de límites en `ai_settings`.
- **Pruebas**: `ProposedActionFlowTest` (ciclo de vida, concurrencia, 404/403/409 y auditoría), `ProposedStaffActionsTest` (aviso, tarea y mensaje: 0 efectos al proponer, 1 al confirmar e igual al repetir; sin asignación 403 y 0 efectos; `create_closure` no propone; borrador con el cubo lleno → 429), `AssistantDraftTest` y `ModuleBoundariesTest`. Escenarios protegidos CP-43 y CP-44.
- **Vistas**: `frontend/src/features/assistant/proposals/` (tarjeta en el chat y bandeja con confirmar o descartar; región viva, diálogo de alerta para cancelar a terceros y cerrar) y `frontend/src/features/comms/AssistantDraft*` (botón «Redactar con el asistente»).

```mermaid
sequenceDiagram
  participant P as Persona
  participant M as Modelo
  participant A as assistant
  participant D as Módulo dueño
  P->>A: pregunta
  A->>M: turno con herramientas del rol
  M->>A: propose_* (parámetros)
  A->>D: validación previa (sin escribir)
  A->>A: ai_proposed_action = pending
  A-->>P: tarjeta con resumen y tiempo restante
  P->>A: POST …/confirm (botón)
  A->>A: FOR UPDATE, relee y revalida
  A->>D: ejecuta con la identidad de quien confirma
  D-->>A: resultado o rechazo
  A-->>P: confirmed o failed (mismo resultado al repetir)
```
La secuencia muestra que el modelo solo llega hasta la propuesta: la ejecución empieza con una petición de la persona y la autoriza el módulo dueño.

Preguntas de defensa:
9. **¿Cómo se garantiza que el asistente no ejecuta nada por su cuenta?** El modelo no tiene herramienta de confirmación; la única vía es `POST …/confirm`, que exige la sesión de quien propuso. Un «confirmado» escrito en el chat es texto y no tiene efecto. Ver [`ProposalService`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/assistant/internal/actions/ProposalService.java) y `ProposedActionFlowTest`.
10. **¿Qué pasa si se pulsa «Confirmar» dos veces o desde dos pestañas?** El bloqueo de fila serializa las peticiones; la primera ejecuta y las demás encuentran `confirmed` y devuelven el mismo resultado. Ver [`ProposalDecisions`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/assistant/internal/actions/ProposalDecisions.java).
11. **¿Y si la persona perdió el acceso al espacio entre proponer y confirmar?** Al confirmar se revalidan el rol vigente de la sesión y el ámbito, no los que traía la propuesta: responde 403 y la propuesta queda `failed` sin efecto (INV-05). Ver `ProposedStaffActionsTest`.
12. **¿Por qué se guarda una huella de los parámetros?** Para detectar cualquier cambio entre la propuesta que la persona leyó y lo que se ejecutaría; si no coincide, la propuesta falla con `params_mismatch` y hay que pedir una nueva.
13. **¿Cómo se defiende de una instrucción escondida en un aviso o comentario?** Las herramientas que proponen se retiran del turno en cuanto entra texto libre de terceros, y aun si se propusiera algo, nada ocurre sin la confirmación explícita de la persona (CP-44). Ver [`ProposalPort`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/assistant/internal/tools/ProposalPort.java).

## F5 · Cimientos (LOTE-F5-01)
El lote fija, antes de las implementaciones, dos interfaces que otros módulos implementan: [`NoticeDrafts`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/assistant/api/NoticeDrafts.java) (guarda un borrador, nunca publica) y [`ProposedActionHandler`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/assistant/api/ProposedActionHandler.java) (valida y ejecuta una acción propuesta). La dependencia queda invertida: el módulo destino depende de `assistant :: api`, y así no hay ciclos (CP-03). La migración [`V202611291060`](../../../backend/src/main/resources/db/migration/assistant/V202611291060__assistant_f5.sql) crea `ai_proposed_action` y los límites en `ai_settings`.

## CAMBIO-019 · «¿Conviene ir ahora?» (mejora 22)
**Justificación.** Responde en una o dos frases la pregunta previa a la visita, desde la ficha del espacio (requiere sesión).
**Qué usa.** Solo datos públicos: horario, ocupación vigente (15 min), cierres vigentes o en las próximas 6 h, clima solo si está activo y el espacio no es cerrado, índice UV solo en espacios no cerrados (lectura vigente o, si falta, el del pronóstico activo) y avisos publicados para todo público.
**Técnicas y tecnologías.** `POST /api/v1/spaces/{space_id}/visit-advice` (10 por minuto y persona). [`VisitAdviser`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/assistant/internal/visit/VisitAdviser.java) hace una sola llamada al modelo de lenguaje, sin herramientas, dentro del presupuesto de IA; la salida pasa el filtro de seguridad y el verificador de cifras y se recorta a dos frases. Con la IA apagada o sin presupuesto, o si la respuesta tiene cifras sin respaldo o habla de un dato ausente, se responde por reglas ([`VisitFacts`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/assistant/internal/visit/VisitFacts.java)) y la respuesta declara su origen (`ai` o `rules`).

```mermaid
flowchart LR
  A[Datos públicos] --> B{IA y presupuesto}
  B -- no --> R[Respuesta por reglas]
  B -- sí --> M[Una llamada sin herramientas]
  M --> V{Filtro y cifras verificadas}
  V -- pasa --> S[Respuesta de IA]
  V -- no pasa --> R
```

**Marcos y fuentes.** OWASP Top 10 for LLM Applications 2025 (https://genai.owasp.org/llm-top-10/): LLM01, el texto libre de los avisos viaja delimitado como dato no confiable y enmascarado; LLM06, sin herramientas ni acciones. NIST AI RMF 1.0, NIST AI 100-1 (https://www.nist.gov/itl/ai-risk-management-framework): degradación a reglas y origen visible. ISO 37122:2019: información útil a la ciudadanía [NO VERIFICADO: texto no consultado].
**Tablas, eventos e invariantes.** Sin tablas ni eventos nuevos: la llamada y su costo se registran como las demás (`ai_call` y presupuestos). INV-09 (cifras verificadas y modo sin IA) e INV-15 (presupuesto).
**Indicadores.** IND-27 e IND-29: la llamada y su costo entran en el registro de uso de IA (CALCULADO); su efecto en los valores [NO VERIFICADO].
**Procedimiento de respuesta (mejora 1).** La herramienta de alertas devuelve los pasos y la consecuencia de las alertas no cerradas ([`alerting.md`](alerting.md)).
**Configuración.** Ninguna propia: usa los interruptores `ai` y `ai_assistant` y el presupuesto vigente. Respuesta con el modelo real [NO VERIFICADO].

**Preguntas de defensa.**
1. **¿Cómo se evita que un aviso redactado con mala intención dé órdenes al modelo?** Va delimitado como dato, no hay herramientas que ejecutar y la salida se filtra.
2. **¿Qué pasa si el modelo inventa una cifra?** El verificador la detecta y se entrega la respuesta por reglas.
3. **¿Por qué no menciona el clima en un espacio cerrado?** El dato no se entrega y, si el texto lo menciona, se descarta ([`VisitFactsTest`](../../../backend/src/test/java/pe/edu/pucp/tesis/spazia/assistant/internal/visit/VisitFactsTest.java)).

## CAMBIO-020 · Qué datos usa «¿Conviene ir ahora?»
**Condiciones vigentes.** Ocupación, temperatura, humedad e índice UV salen de la misma lectura que el mapa (`shared.LiveStateSource`): un dato con más de dos periodos de publicación llega «sin dato» y no se usa. Sustituye al margen de 15 min descrito en CAMBIO-019.
**Temperatura y humedad.** La temperatura medida vale también en un espacio cerrado; sin medición se usa la del pronóstico (solo en espacios no cerrados que la muestran). La categoría de calor es la del índice de calor del NWS (`telemetry.ComfortIndex`); la humedad solo se menciona cuando sube esa categoría. Desde «moderado» la respuesta pide hidratarse y desde «muy alto» (peligro) sugiere esperar.
**Aforo.** La capacidad se entrega al modelo solo junto a una ocupación conocida y como «aforo máximo permitido»; se descarta la respuesta que hable de ocupación, temperatura o humedad sin dato, o de «aforo actual» (`visit.v2`).

**Preguntas de defensa.**
1. **¿Por qué no basta con decir los grados?** Con humedad alta el cuerpo disipa peor el calor; el índice de calor lo resume con una norma citable.
2. **¿Y si el sensor deja de enviar?** El dato vence y la respuesta lo omite; no se muestra un valor viejo ni cero (INV-03).
