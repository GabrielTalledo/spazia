# Módulo `assistant`

**Estado.** Implementado en F4 (LOTE-F4-02, SPEC-019): chat por rol con herramientas, barreras en capas, cuotas y presupuestos atómicos, tope por espacio, interruptores y modo sin IA con consultas guiadas.

## 1. Responsabilidad
Conversaciones, herramientas y cuotas del asistente (FE-74, FE-84, FE-85; D-10, D-11). Las herramientas llaman a consultas públicas de cada módulo dueño (`*/api/query/*`) con la identidad y el alcance de quien pregunta; nunca generan SQL ni leen tablas ajenas. El modelo entra por el puerto `ModelPort`. Qué no hace: no ejecuta acciones (T-17, T-20 y T-21 quedan fuera de F4) ni guarda el texto de preguntas o respuestas fuera de la conversación.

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

## Preguntas de defensa
1. **¿Cómo se impide que dos preguntas simultáneas superen un tope?** Cada reserva es una sola transacción de UPSERT condicionales sobre cuota, presupuesto del espacio y de plataforma; si alguno no cabe, no se reserva nada. Ver [`JdbcAiBudget`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/assistant/internal/budget/JdbcAiBudget.java) y `AssistantFlowTest`.
2. **¿Puede el modelo leer datos que la persona no ve?** No: el modelo solo pide herramientas; `ToolExecutor` vuelve a autorizar cada llamada con la identidad de quien pregunta y usa las consultas públicas del módulo dueño (`AssistantScopeTest`).
3. **¿Qué pasa si el modelo inventa una cifra?** El verificador la compara con los resultados del turno (chat) o con los hechos (narración); en la narración un párrafo con una cifra sin respaldo no se publica (`NarrationVerifierTest`, `FigureVerifierTest`).
4. **¿Por qué la caché de narración va antes de la reserva?** Para que un resultado ya pagado no vuelva a cobrar presupuesto; la clave combina la función, el modelo, la versión del *prompt* y el hash de los hechos, así que cambiar cualquiera de ellos fuerza una narración nueva.
