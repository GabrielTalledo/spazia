# Módulo `assistant`

**Estado.** Implementado en F4 (LOTE-F4-02, SPEC-019): chat por rol con herramientas, barreras en capas, cuotas y presupuestos atómicos, tope por espacio, interruptores y modo sin IA con consultas guiadas.

## 1. Responsabilidad
Conversaciones, herramientas y cuotas del asistente (FE-74, FE-84, FE-85; D-10, D-11). Las herramientas llaman a consultas públicas de cada módulo dueño (`*/api/query/*`) con la identidad y el alcance de quien pregunta; nunca generan SQL ni leen tablas ajenas. El modelo entra por el puerto `ModelPort`. Qué no hace: no ejecuta acciones (T-20 solo redacta un borrador y T-21 no se ofrece; ver § LOTE-F4-08) ni guarda el texto de preguntas o respuestas fuera de la conversación.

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

- **Barreras** (`guard/`, SPEC-019 R3): `TextNormalizer` quita invisibles, pliega Unicode, homoglifos, tildes y *leetspeak* y decodifica tramos base64 o hexadecimales antes de los patrones (`injection-patterns.v2.txt`); `IntentClassifier` pide al modelo una clasificación corta (`in_scope`, `out_of_scope`, `unsafe`, `injection`) con `guard.v1.md` y, ante una salida fuera de esquema, no responde; `ToolDataGuard` reemplaza por un aviso neutro el texto de una herramienta que contenga instrucciones (inyección indirecta, LLM01); `OutputValidator` bloquea el código de control de `SystemPrompt` (aleatorio por arranque, revela una fuga del *prompt*), secretos, trazas y marcado ejecutable. `GuardLog` registra capa, motivo, huella SHA-256 y longitud, nunca el texto.
- **Memoria y caché** (`chat/`): `ChatMemory` envía completas las últimas 3 interacciones y resume las anteriores sin llamar al modelo; `ResponseCache` guarda respuestas 5 min por rol, espacio, día de Lima, versión del *prompt* y pregunta normalizada, y antes de reutilizar una vuelve a ejecutar sus consultas con la autorización de quien pregunta: si los datos cambiaron, no hay acierto. `MessagesBody` marca hasta 3 puntos de caché del *prompt* (prefijo, historial y último mensaje).
- **Resiliencia** (`ModelGateway`, `HttpModelAdapter`, SPEC-019 R10): hasta 3 intentos con espera exponencial que respeta `retry-after` (tope 15 s) dentro de 45 s; los errores del cliente no se reintentan ni abren el circuito; una credencial rechazada (401, 403) deja el proveedor no disponible 5 min; el estado semiabierto admite una sola sonda. `TokenEstimator` estima la entrada a 3,3 caracteres por *token* (ESTIMADO) y solo pide el conteo exacto cerca del tope.
- **Costo y trazas**: `CallRecorder` registra *tokens* con caché leída y escrita, el identificador de petición del proveedor y los parámetros efectivos.
- **Herramientas** (`tools.v2.json`, SPEC-019 R1): `operator` y `admin` disponen ahora de T-17 (`AnomalyRules`: anomalías por reglas y estadística robusta, cada una con su regla y valor de referencia; umbrales [SUPUESTO]) y T-20 (`AnnouncementDraft`: borrador de aviso por plantilla que nunca se publica ni envía, `sent = false`; toma el nombre del espacio de `SpaceDirectory.name`). T-21 no se ofrece.
- **Cuota sin preguntas** (R9, CP-33): `GET /assistant/quota` informa `mode = no_ai` con `reason = quota_exhausted` (`user`) o `budget_exhausted` (`operator`, `admin`); el envío sigue respondiendo 429.
- **Consumo en CSV** (FE-116, OpenAPI 1.15.0): `GET /assistant/calls` con `Accept: text/csv` entrega todas las filas filtradas (`AiCallsCsv`), en español, sin identificadores ni texto y con las celdas que empiezan por `=`, `+`, `-` o `@` neutralizadas; más de 10 000 filas responde 422.
- **Narración de reportes**: `InsightParser` filtra sin modelo los hallazgos, conclusiones y recomendaciones que devuelve la narración (ver [`reporting.md`](reporting.md)).
- **Tablas** (`V202611281900__assistant_guard_trace`): `ai_call` suma `provider_request_id` y `effective_params`; `ai_block_event`, `content_sha256` y `content_length`; `ai_response_cache` admite la función `assistant`. Configuración nueva en `spazia.assistant.*`: `prompt-version`, `injection-patterns-version`, `history-turns`, `response-cache.ttl`, `intent`, `retry`, `credential-cooldown` y `model`.
- **Pruebas**: `AssistantParityTest` (caché, clasificador, validación de salida y trazas), `ChatMemoryTest`, `ModelResilienceTest`, `PromptResourcesTest`, `ToolCatalogV2Test`, `AdvisoryToolsTest` (T-17 y T-20), además de `GuardLayersTest`, `HttpModelAdapterTest` y `AiUsageNoContentTest` ampliadas.

## Preguntas de defensa
1. **¿Cómo se impide que dos preguntas simultáneas superen un tope?** Cada reserva es una sola transacción de UPSERT condicionales sobre cuota, presupuesto del espacio y de plataforma; si alguno no cabe, no se reserva nada. Ver [`JdbcAiBudget`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/assistant/internal/budget/JdbcAiBudget.java) y `AssistantFlowTest`.
2. **¿Puede el modelo leer datos que la persona no ve?** No: el modelo solo pide herramientas; `ToolExecutor` vuelve a autorizar cada llamada con la identidad de quien pregunta y usa las consultas públicas del módulo dueño (`AssistantScopeTest`).
3. **¿Qué pasa si el modelo inventa una cifra?** El verificador la compara con los resultados del turno (chat) o con los hechos (narración); en la narración un párrafo con una cifra sin respaldo no se publica (`NarrationVerifierTest`, `FigureVerifierTest`).
4. **¿Por qué la caché de narración va antes de la reserva?** Para que un resultado ya pagado no vuelva a cobrar presupuesto; la clave combina la función, el modelo, la versión del *prompt* y el hash de los hechos, así que cambiar cualquiera de ellos fuerza una narración nueva.
5. **¿Puede la caché del chat entregar a una persona datos de otra?** No: antes de reutilizar una respuesta se vuelven a ejecutar sus consultas con la autorización de quien pregunta, y solo hay acierto si la huella de los datos coincide. Ver [`ResponseCache`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/assistant/internal/chat/ResponseCache.java) y `AssistantParityTest`.
6. **¿Qué pasa si el clasificador de intención devuelve algo inesperado?** Falla cerrado: la pregunta no se responde. Ver [`IntentClassifier`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/assistant/internal/guard/IntentClassifier.java).
