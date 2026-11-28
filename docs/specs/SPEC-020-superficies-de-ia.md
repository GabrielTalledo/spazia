# SPEC-020 · Superficies de IA: gráficos declarativos, resumen de reportes verificado, panel de IA, costos y exportaciones seguras

| Campo | Valor |
|---|---|
| **Fase** | F4 (contratos en LOTE-F4-01; implementación en LOTE-F4-02 para T-19 y en LOTE-F4-03 para el resto) |
| **Estado** | borrador |
| **FE** | FE-110, FE-115, FE-116, FE-93 |
| **RF** | RF-17, RF-14 (reportes) |
| **RNF** | RNF-19, RNF-11, RNF-14 |
| **D** | D-10, D-11, D-17, D-25 |
| **INV** | INV-09, INV-05, INV-15 |
| **PV/CP** | PV-08 (gráficos válidos dentro de «herramientas correctas»), CP-33, CP-37 |
| **SD** | SD-08, SD-16 |
| **SR** | SR-07, SR-08, SR-12 |
| **Deltas activos** | DLT-019 (cifra no verificada se marca y bloquea la publicación), DLT-037 |
| **Fuentes leídas íntegras** | 02 §7 y §7.1 (T-06, T-08, T-10..T-12, T-14, T-15, T-19), §5.11 (FE-93, FE-110, FE-113, FE-115, FE-116); 03 D-10 (gráfico declarativo validado contra esquema; caché de respuesta solo para entradas deterministas: *hash* del reporte); DELTAS DLT-019; 06_apoyo SR-07, SR-08, SR-12; SPEC-019 (barreras, presupuesto) |

Depende de SPEC-019 (barreras, `AiBudget`, `ai_tool_result`, `ai_response_cache`, interruptores). [SUPUESTO] = valor decidido sin cifra en el diseño.

## 1. Requisitos

**Historias por rol.**
- Como `user`, `operator` o `admin`, quiero que el asistente me muestre un gráfico de lo que respondió, con las mismas cifras de la respuesta.
- Como `operator`, quiero un resumen en prosa de un reporte cuyas cifras estén comprobadas, y no poder publicarlo si alguna no lo está.
- Como `admin`, quiero ver uso, costo, caché y bloqueos de la IA sin leer el contenido de nadie, y el costo del mes con su proyección por servicio.

**Requisitos (EARS).**
- **R1 (FE-110).** Cuando el modelo llama a `render_chart` (T-19) con 1 a 4 `result_id` y un tipo, el sistema debe construir en el servidor un `ChartSpec` con los datos de esos resultados mediante la proyección fija de cada herramienta, validarlo contra `contracts/schemas/chart-spec.v1.schema.json` y emitirlo por el evento SSE `chart`; el modelo nunca aporta puntos, títulos ni etiquetas.
- **R2.** Cuando un `result_id` no pertenece al usuario y a la conversación, venció o su herramienta no es graficable, el sistema debe devolver al modelo un error de herramienta (`result_not_found` o `not_chartable`) y no emitir gráfico.
- **R3.** La web debe dibujar el `ChartSpec` con el componente de gráficos del catálogo (sin HTML ni código provenientes del modelo), con tabla alternativa accesible y unidades.
- **R4 (FE-115, DLT-019).** Cuando un `operator` o `admin` pide el resumen de un reporte listo, el sistema debe recalcular los hechos deterministas del reporte, obtener su *hash*, pedir la narración al puerto `reporting.ReportNarrator` y verificar cada cifra del texto contra los hechos; la cifra que no coincide se marca `verified = false` y el resumen queda `blocked`.
- **R5.** Cuando el resumen tiene `unverified_count > 0`, el sistema debe rechazar su publicación con 409 `unverified_figures`; el texto generado no se edita a mano, solo se regenera.
- **R6.** Cuando se pide un resumen de un reporte cuyo *hash* de contenido ya tiene narración en caché con el mismo modelo y versión de *prompt*, el sistema debe devolverla sin llamar al modelo ni descontar presupuesto (`cached = true`), salvo `force = true`.
- **R7.** Cuando el resumen se publica, el sistema debe volver a generar el PDF del reporte con una primera sección «Resumen» rotulada como contenido generado y auditar `report.summary_published`.
- **R8.** Cuando el interruptor efectivo `ai_report_summary` está apagado o el proveedor no responde, el sistema debe responder 409 (`ai_disabled`, `ai_unavailable`) y el reporte sigue completo sin resumen (INV-09).
- **R9 (FE-116).** El sistema debe ofrecer al `admin` un panel `/admin/ai` con: consumo por día, espacio, rol y función; preguntas, llamadas, *tokens*, aciertos de caché, costo confirmado y reservado, latencia p95, bloqueos por capa y estado del proveedor; la configuración de cuotas y topes (SPEC-019) y los interruptores. Ninguna vista muestra el texto de preguntas, respuestas ni resultados.
- **R10 (FE-93).** El sistema debe mostrar en `/admin/costs` el costo del mes por servicio con su base (`measured` o `estimated`), la proyección lineal a fin de mes y el costo de IA tomado de `assistant.AiSpendQuery`, con la fecha del dato.
- **R11 (SR-07).** Cuando se exporta CSV o XLSX, el sistema debe neutralizar toda celda de texto que empiece por `=`, `+`, `-`, `@`, tabulador o retorno de carro anteponiendo un apóstrofo, y escribir las celdas XLSX de texto como tipo cadena.
- **R12 (SR-08).** Cuando se emite la URL de descarga de un reporte, el sistema debe auditar `report.exported` con reporte, formato y usuario.
- **R13 (SR-12).** Cuando se firma la URL de descarga, el sistema debe fijar `response-content-disposition = attachment; filename="<nombre legible>.<ext>"` y `response-content-type` según el formato, con vigencia ≤ 15 min.

**Criterios de aceptación.**
- **R1.** Dado T-11 sobre ruido con 24 horas, cuando el modelo pide `render_chart(result_ids=[r], chart_type=bar)`, entonces el evento `chart` valida contra `chart-spec.v1`, tiene 24 puntos iguales a los del resultado y `y_unit = "dB(A)"`.
- **R2.** Dado un `result_id` de otra conversación del mismo usuario, cuando se cita, entonces error `result_not_found` y ningún evento `chart`.
- **R4/R5.** Dado un modelo falso que escribe una cifra ausente de los hechos, cuando se genera el resumen, entonces `status = blocked`, `unverified_count = 1` y `publishReportSummary` responde 409 `unverified_figures`.
- **R6.** Dados dos pedidos del mismo reporte sin cambios, cuando se pide el segundo, entonces `cached = true` y el gasto del espacio no cambia.
- **R8.** Dado `ai_report_summary` apagado, cuando se pide el resumen, entonces 409 `ai_disabled` y la descarga del reporte responde 200.
- **R9.** Dada la respuesta de `getAiUsage`, `listAiCalls` y `listAiBlocks`, cuando se inspecciona, entonces no hay ningún campo de texto libre del usuario o del modelo; un `operator` recibe 403.
- **R10.** Dado el día 10 de un mes de 30 días con 3,00 USD medidos de un servicio, cuando se consulta, entonces `projected_usd = 9,00` (CALCULADO) y `basis = estimated` en la proyección.
- **R11.** Dada una reserva titulada `=HYPERLINK("x")`, cuando se exporta CSV, entonces la celda es `'=HYPERLINK("x")`.
- **R12/R13.** Dada una descarga, cuando se firma, entonces la URL lleva ambos parámetros y existe una fila de auditoría `report.exported`.

**Fuera de alcance.** Envío del parte diario (SPEC-021; reutiliza el puerto narrador); T-17, T-20 y T-21; edición manual del texto generado; registro de modelos `/admin/models` (SPEC-023).

## 2. Diseño

### 2.1 Contratos (cerrados; `spazia-api` 1.11.0, aditivo)

Todas las operaciones llevan etiqueta, `x-roles` y 400, 401, 403, 404 con `application/problem+json`; 409 → `Conflict`, 429 → `TooManyRequests` con `Retry-After`.

**Operaciones nuevas.**

| operationId | Método y ruta | Tag | x-roles | Petición | 2xx | Errores y `code` |
|---|---|---|---|---|---|---|
| `getAiUsage` | GET `/api/v1/assistant/usage` (query `from` date, `to` date, ambos requeridos, rango ≤ 92 días; `space_id` opcional; `group_by` enum `day | space | role | feature`, por omisión `day`) | assistant | admin | — | 200 `AiUsageSummary` | 400 (`invalid_range`), 401, 403, 404 |
| `listAiCalls` | GET `/api/v1/assistant/calls` (query `from` date-time, `to` date-time, `space_id`, `feature`, `status`, `cursor`, `limit` 1..200 por omisión 50) | assistant | admin | — | 200 `AiCallPage` | 400, 401, 403, 404 |
| `listAiBlocks` | GET `/api/v1/assistant/blocks` (query `from`, `to` date-time, `layer` enum de capas, `cursor`, `limit`) | assistant | admin | — | 200 `AiBlockPage` | 400, 401, 403, 404 |
| `getReportSummary` | GET `/api/v1/spaces/{space_id}/reports/{report_id}/summary` | reporting | operator, admin | — | 200 `ReportSummary` | 400, 401, 403, 404 (sin resumen o reporte inexistente) |
| `generateReportSummary` | POST `/api/v1/spaces/{space_id}/reports/{report_id}/summary` | reporting | operator, admin | `ReportSummaryRequest` (opcional) | 200 `ReportSummary` | 400, 401, 403, 404, 409 (`report_not_ready`, `report_kind_not_supported`, `ai_disabled`, `ai_unavailable`, `summary_published`), 429 (`budget_exhausted`, `space_cap_reached`, `platform_budget_exhausted`, `regeneration_limit`) |
| `publishReportSummary` | POST `/api/v1/spaces/{space_id}/reports/{report_id}/summary/publish` | reporting | operator, admin | — | 200 `ReportSummary` | 400, 401, 403, 404, 409 (`unverified_figures`, `summary_published`, `summary_stale`) |

`listAiCalls` y `listAiBlocks` usan el paginado por cursor existente (`cursor` opaco, `next_cursor` nulo al final). `summary_stale`: el *hash* actual del reporte difiere del resumen. Solo `kind` ∈ {`weekly`, `monthly`, `custom`, `bulletin`} admite resumen (el parte diario tiene su propio flujo, SPEC-021). `regeneration_limit`: más de 3 generaciones con `force` por reporte y día [SUPUESTO].

**Esquemas nuevos.**

```yaml
AiUsageSummary:
  type: object
  required: [from, to, group_by, totals, groups, provider_status]
  properties:
    from: {type: string, format: date}
    to: {type: string, format: date}
    group_by: {type: string, enum: [day, space, role, feature]}
    provider_status: {type: string, enum: [available, unavailable, unknown]}
    totals: {$ref: '#/components/schemas/AiUsageBucket'}
    groups:
      type: array
      items:
        allOf:
        - $ref: '#/components/schemas/AiUsageBucket'
        - type: object
          required: [key, label]
          properties:
            key: {type: string, maxLength: 64}     # fecha, uuid del espacio, rol o función
            label: {type: string, maxLength: 120}  # rótulo legible
AiUsageBucket:
  type: object
  required: [questions, calls, input_tokens, output_tokens, cache_read_tokens, cache_hit_ratio, response_cache_hits, cost_usd, reserved_usd, p95_latency_ms, blocks_by_layer, refusals, omitted_figures]
  properties:
    questions: {type: integer, minimum: 0}
    calls: {type: integer, minimum: 0}
    input_tokens: {type: integer, minimum: 0}
    output_tokens: {type: integer, minimum: 0}
    cache_read_tokens: {type: integer, minimum: 0}
    cache_hit_ratio: {type: [number, 'null'], minimum: 0, maximum: 1}
    response_cache_hits: {type: integer, minimum: 0}
    cost_usd: {type: number, minimum: 0}
    reserved_usd: {type: number, minimum: 0}
    p95_latency_ms: {type: [integer, 'null'], minimum: 0}
    blocks_by_layer:
      type: object
      required: [prefilter, intent, authorization, output]
      properties:
        prefilter: {type: integer, minimum: 0}
        intent: {type: integer, minimum: 0}
        authorization: {type: integer, minimum: 0}
        output: {type: integer, minimum: 0}
    refusals: {type: integer, minimum: 0}
    omitted_figures: {type: integer, minimum: 0}
AiCallPage:
  type: object
  required: [items, next_cursor]
  properties:
    next_cursor: {type: [string, 'null']}
    items:
      type: array
      items:
        type: object
        required: [question_id, created_at, feature, role, space_name, status, steps, tool_calls, tools, model, prompt_version, input_tokens, output_tokens, cache_read_tokens, cost_usd, latency_ms, block_layer, omitted_figures]
        properties:
          question_id: {type: string, format: uuid}
          created_at: {type: string, format: date-time}
          feature: {type: string, enum: [assistant, report_summary, daily_ops]}
          role: {type: [string, 'null'], enum: [user, operator, admin, null]}
          space_name: {type: string, maxLength: 120}
          status: {type: string, enum: [reserved, answered, refused, failed, released]}
          steps: {type: integer, minimum: 0, maximum: 3}
          tool_calls: {type: integer, minimum: 0, maximum: 12}
          tools: {type: array, items: {type: string, pattern: '^T-[0-9]{2}$'}}
          model: {type: [string, 'null']}
          prompt_version: {type: string}
          input_tokens: {type: integer, minimum: 0}
          output_tokens: {type: integer, minimum: 0}
          cache_read_tokens: {type: integer, minimum: 0}
          cost_usd: {type: [number, 'null'], minimum: 0}
          latency_ms: {type: [integer, 'null'], minimum: 0}
          block_layer: {type: [string, 'null'], enum: [prefilter, intent, authorization, output, null]}
          omitted_figures: {type: integer, minimum: 0}
AiBlockPage:
  type: object
  required: [items, next_cursor]
  properties:
    next_cursor: {type: [string, 'null']}
    items:
      type: array
      items:
        type: object
        required: [ts, feature, layer, reason_code, role, space_name]
        properties:
          ts: {type: string, format: date-time}
          feature: {type: string, enum: [assistant, report_summary, daily_ops]}
          layer: {type: string, enum: [prefilter, intent, authorization, output]}
          reason_code: {type: string, pattern: '^[a-z][a-z0-9_]{2,63}$'}
          role: {type: [string, 'null'], enum: [user, operator, admin, null]}
          space_name: {type: [string, 'null'], maxLength: 120}
ReportSummaryRequest:
  type: object
  additionalProperties: false
  properties:
    force: {type: boolean, default: false}
ReportSummary:
  type: object
  required: [summary_id, report_id, content_hash, status, paragraphs, unverified_count, model, prompt_version, generated_at, published_at, cached, stale]
  properties:
    summary_id: {type: string, format: uuid}
    report_id: {type: string, format: uuid}
    content_hash: {type: string, pattern: '^[0-9a-f]{64}$'}
    status: {type: string, enum: [draft, blocked, published]}
    paragraphs:
      type: array
      maxItems: 8
      items:
        type: object
        required: [text, figures]
        properties:
          text: {type: string, maxLength: 1200}
          figures:
            type: array
            items:
              type: object
              required: [text, start, end, verified]
              properties:
                text: {type: string, maxLength: 40}
                start: {type: integer, minimum: 0}   # posición en text (UTF-16), para marcar
                end: {type: integer, minimum: 0}
                verified: {type: boolean}
                fact_label: {type: [string, 'null'], maxLength: 120}
    unverified_count: {type: integer, minimum: 0}
    model: {type: string}
    prompt_version: {type: string}
    generated_at: {type: string, format: date-time}
    published_at: {type: [string, 'null'], format: date-time}
    cached: {type: boolean}
    stale: {type: boolean}
```

**Esquemas existentes que cambian (opcionales; el servidor los envía siempre desde 1.11.0).**
- `ChartSpec`: `version` (`const: chart-spec.v1`), `x_kind` (`time | category | number`), `y_unit` (string ≤ 16), `title` y etiquetas con `maxLength` en el archivo de esquema; `series[].result_id` (patrón `^r_[0-9a-z]{6,32}$`). En `heatmap` cada serie es una fila (por ejemplo, un día) y cada punto `[x, valor]`, compatible con el `prefixItems` actual.
- `CostSummary.items[]`: `projected_usd` (número | null), `as_of` (date-time | null). `CostSummary`: `projected_total_usd` (número | null), `ai_usd` (número | null), `ai_reserved_usd` (número | null), `as_of` (date-time | null), `days_elapsed` (entero), `days_in_month` (entero).
- `Report`: `summary_status` (`none | draft | blocked | published`, `readOnly`).
- `Download`: sin cambio (el nombre del archivo va en la firma, R13).

**Archivo nuevo `contracts/schemas/chart-spec.v1.schema.json`** (JSON Schema 2020-12; el `ChartSpec` del OpenAPI debe ser compatible: todo `chart-spec.v1` válido valida contra él; la prueba de contratos lo comprueba con ejemplos).

```json
{
  "$schema": "https://json-schema.org/draft/2020-12/schema",
  "$id": "https://spazia.pe/schemas/chart-spec.v1.schema.json",
  "title": "Especificación declarativa de gráfico v1",
  "type": "object",
  "additionalProperties": false,
  "required": ["version", "chart_type", "title", "x_kind", "x_label", "y_label", "y_unit", "series", "result_ids"],
  "properties": {
    "version": {"const": "chart-spec.v1"},
    "chart_type": {"enum": ["line", "bar", "area", "scatter", "heatmap"]},
    "title": {"type": "string", "minLength": 1, "maxLength": 120},
    "x_kind": {"enum": ["time", "category", "number"]},
    "x_label": {"type": "string", "maxLength": 60},
    "y_label": {"type": "string", "maxLength": 60},
    "y_unit": {"type": "string", "maxLength": 16},
    "result_ids": {"type": "array", "minItems": 1, "maxItems": 4, "uniqueItems": true,
                   "items": {"type": "string", "pattern": "^r_[0-9a-z]{6,32}$"}},
    "series": {
      "type": "array", "minItems": 1, "maxItems": 8,
      "items": {
        "type": "object", "additionalProperties": false,
        "required": ["name", "result_id", "points"],
        "properties": {
          "name": {"type": "string", "minLength": 1, "maxLength": 60},
          "result_id": {"type": "string", "pattern": "^r_[0-9a-z]{6,32}$"},
          "points": {
            "type": "array", "minItems": 1, "maxItems": 500,
            "items": {"type": "array", "minItems": 2, "maxItems": 2,
                      "prefixItems": [{"type": ["string", "number"]}, {"type": ["number", "null"]}]}
          }
        }
      }
    }
  },
  "allOf": [
    {"if": {"properties": {"x_kind": {"const": "time"}}},
     "then": {"properties": {"series": {"items": {"properties": {"points": {"items": {"prefixItems": [{"type": "string", "format": "date-time"}, true]}}}}}}}},
    {"if": {"properties": {"x_kind": {"const": "number"}}},
     "then": {"properties": {"series": {"items": {"properties": {"points": {"items": {"prefixItems": [{"type": "number"}, true]}}}}}}}},
    {"if": {"properties": {"x_kind": {"const": "category"}}},
     "then": {"properties": {"series": {"items": {"properties": {"points": {"items": {"prefixItems": [{"type": "string", "maxLength": 40}, true]}}}}}}}},
    {"if": {"properties": {"chart_type": {"const": "heatmap"}}},
     "then": {"properties": {"x_kind": {"const": "category"}}}}
  ]
}
```

Regla adicional del servidor (no expresable en el esquema): ≤ 2 000 puntos en total; cada `series[].result_id` ∈ `result_ids`. Ejemplos válidos e inválidos en `contracts/examples/chart-spec/` (al menos uno por `chart_type` y tres inválidos: punto con 3 elementos, serie sin `result_id`, `version` distinta).

**Proyección por herramienta** (catálogo del servidor `assistant/charts/projections.v1.json`; el título sale del catálogo de textos, nunca del modelo).

| Herramienta | Tipos admitidos | `x_kind` | Series | `y_unit` |
|---|---|---|---|---|
| T-06 `peak_hours` | bar, line | category (hora «07:00») | 1: ocupación media | % |
| T-08 `summarize_variable` | line, area, scatter | time | 1 por variable con la serie agregada usada por la herramienta | unidad de la variable |
| T-10 `compare_periods` | bar | category (estadístico) | 2: periodo A y periodo B | unidad de la variable |
| T-11 `hourly_profile` | line, bar, heatmap | category (hora) | line/bar: p50 y p90; heatmap: 1 por día de la semana | unidad de la variable |
| T-12 `get_indicator` | bar, line | time o category según el indicador | 1 | unidad del indicador |
| T-14 `reservation_stats` | bar, line | category (agrupación) o time | 1 por indicador IND-13..IND-18 pedido | según IND |
| T-15 `data_quality` | bar | category (dimensión) | 1: completitud | % |

Otras herramientas → `not_chartable`. Tipo no admitido para la herramienta → `chart_type_not_supported`. Varios resultados se combinan solo si comparten `x_kind` y unidad; si no, `incompatible_results`.

### 2.2 Módulos y puertos Java

`reporting` no depende de `assistant`. La narración se resuelve con un SPI definido en el paquete base de `reporting` e implementado por `assistant` en `assistant/internal/narration/**`; `reporting` lo obtiene con `ObjectProvider<ReportNarrator>` y, si no hay *bean* (por ejemplo, en pruebas de módulo), trata la respuesta como `AI_DISABLED`.

```java
// reporting (paquete base) — SPI
public interface ReportNarrator {
  Narration narrate(NarrationRequest request);
}
public record NarrationRequest(NarrationKind kind, UUID spaceId, UUID requestedBy /* null en tareas */,
                               String contentHash, List<Fact> facts, LocalDate periodFrom, LocalDate periodTo,
                               boolean force) {
  public enum NarrationKind { REPORT_SUMMARY, DAILY_OPS }
}
public record Fact(String factId, String label, BigDecimal value /* null si es texto */, String unit,
                   String text /* null si es número; texto no confiable: se delimita y trunca */) {}
public record Narration(Status status, List<Paragraph> paragraphs, int unverifiedCount, String model,
                        String promptVersion, boolean cached, BigDecimal costUsd, String denialCode /* null salvo BUDGET_EXHAUSTED */) {
  public enum Status { OK, AI_DISABLED, AI_UNAVAILABLE, BUDGET_EXHAUSTED }
  public record Paragraph(String text, List<Figure> figures) {}
  public record Figure(String text, int start, int end, BigDecimal value, String factId /* null si no verificó */, boolean verified) {}
}

// assistant (paquete base) — consulta para FE-93 (definida en SPEC-019)
public interface AiSpendQuery { AiMonthSpend monthSpend(YearMonth month); /* … */ }

// operations.internal.costs
public interface CloudCostSource {
  /** Costo acumulado del mes por servicio; vacío si la métrica no está disponible. */
  List<ServiceCost> monthToDate(YearMonth month);
  record ServiceCost(String service, BigDecimal amountUsd, Instant asOf) {}
}
```

Implementación de la narración (`assistant/internal/narration`): interruptor efectivo (`AI_REPORT_SUMMARY` o `AI_DAILY_OPS`) → `AiBudget.reserve(Feature.REPORT_SUMMARY|DAILY_OPS, …)` (en tareas sin usuario solo cuentan el tope del espacio y el de la plataforma) → caché `ai_response_cache` con clave `sha256(feature | model | prompt_version | content_hash)` (vigencia 30 días [SUPUESTO]) → `ModelPort` sin herramientas, con los hechos delimitados en el mensaje → verificador de cifras de SPEC-019 contra `Fact.value` (redondeo a la precisión mostrada, coma o punto decimal, porcentajes) → `confirm`/`release`. Una cifra no verificada no se elimina (a diferencia del chat): se marca, porque DLT-019 pide marcar y bloquear. *Prompts* `assistant/prompts/narration-report.v1.md` y `narration-daily.v1.md`.

Hechos deterministas (`reporting/internal/summary/ReportFacts`): se recalculan desde los parámetros del reporte (espacio, periodo, secciones) con los mismos servicios de consulta que producen el reporte; JSON canónico RFC 8785 de la lista ordenada por `factId`; `content_hash = sha256` en hexadecimal minúsculo. Hasta 60 hechos [SUPUESTO].

Costos (`operations/internal/costs`): `CloudWatchCostSource` lee `AWS/Billing EstimatedCharges` por `ServiceName` en `us-east-1` con `cloudwatch:GetMetricData` (requiere alertas de facturación activas; [NO VERIFICADO] en la cuenta: lo comprueba `dev-infra` en LOTE-F4-03 y lo refleja en la IaC). Sin métrica → `items` con `amount_usd = null`, `basis = estimated` y la IA desde `AiSpendQuery` (`basis = measured`: costo calculado por *tokens* del proveedor). Proyección: `amount × days_in_month / days_elapsed` (`basis = estimated`). Caché de 1 h [SUPUESTO].

Dependencias permitidas que cambian: `operations` agrega `assistant` (ya declarada en SPEC-019). Sin otras.

### 2.3 Datos y migraciones

**`db/migration/reporting/V202611281030__reporting_f4.sql`** (comparte archivo con `daily_ops_report`, SPEC-021).
- `report_summary`: `report_summary_id uuid PK`, `report_id uuid NOT NULL FK report ON DELETE CASCADE`, `space_id uuid NOT NULL FK space`, `content_hash text NOT NULL CHECK (content_hash ~ '^[0-9a-f]{64}$')`, `status text NOT NULL CHECK IN ('draft','blocked','published')`, `paragraphs jsonb NOT NULL` (forma de `ReportSummary.paragraphs`), `unverified_count smallint NOT NULL CHECK (>= 0)`, `model text NOT NULL`, `prompt_version text NOT NULL`, `cached boolean NOT NULL`, `cost_usd numeric(10,6) NOT NULL DEFAULT 0`, `generated_by uuid NOT NULL FK app_user`, `generated_at timestamptz NOT NULL DEFAULT now()`, `published_by uuid NULL FK app_user`, `published_at timestamptz NULL`, `regenerations_today smallint NOT NULL DEFAULT 0`, `regenerations_day date NOT NULL`; `UNIQUE (report_id)` (un resumen vigente por reporte; regenerar reemplaza la fila si no está publicada); `CHECK (status <> 'published' OR unverified_count = 0)`; `CHECK ((status = 'published') = (published_at IS NOT NULL))`. Se borra con el reporte (misma retención).

Sin tablas nuevas en `assistant` ni en `operations` (usa `ai_question`, `ai_call`, `ai_block_event`, `ai_response_cache` de SPEC-019).

### 2.4 Eventos y auditoría
`AuditRequested`: `report.summary_generated`, `report.summary_published`, `report.exported` (SR-08; formato y reporte, sin URL), `assistant.usage_viewed` no se audita (lectura de metadatos). Al publicar, `reporting` encola la regeneración del PDF con el mismo *worker* de reportes y publica de nuevo `ReportReady` (los consumidores existentes son idempotentes por `report_id` y versión).

### 2.5 Seguridad por rol y espacio
- Resumen: `operator` asignado al espacio o `admin`; espacio visible fuera de ámbito → 403; invisible → 404 (DLT-037).
- Panel de IA: solo `admin`; solo metadatos (R9); `space_name` en lugar de identificadores en la interfaz.
- Gráfico: `ai_tool_result` del usuario y la conversación; se revalida `space_ids` contra el alcance actual.
- Exportación: SR-07, SR-08 y SR-12 en `reporting/internal/export` y en el firmador de descargas existente.

## 3. Tareas

| N.º | Lote | Tarea | Cubre | Prueba clave |
|---|---|---|---|---|
| T1 | 01 | `chart-spec.v1.schema.json`, ejemplos y compatibilidad con `ChartSpec` | R1 | `validate_contracts.py` + prueba de ejemplos |
| T2 | 02 | `render_chart` con proyecciones y validación | R1–R3 | `RenderChartTest` (cada fila de la tabla; `result_not_found`; `incompatible_results`) |
| T3 | 03 | Hechos deterministas, *hash* y tabla `report_summary` | R4, R6 | `ReportFactsHashTest` (mismo reporte, mismo *hash*; orden estable) |
| T4 | 03 | Narrador en `assistant/internal/narration` con caché y verificador | R4–R6, R8 | `NarrationVerifierTest` con `FakeModelPort` |
| T5 | 03 | Publicación y regeneración del PDF con sección rotulada | R5, R7 | `PublishSummaryTest` (409 `unverified_figures`, `summary_stale`) |
| T6 | 03 | `getAiUsage`, `listAiCalls`, `listAiBlocks` y web `/admin/ai` | R9 | `AiUsageNoContentTest`; Vitest y E2E `admin` |
| T7 | 03 | Costos con `CloudCostSource`, proyección e IA; web `/admin/costs` | R10 | `CostProjectionTest`; IaC con `cloudwatch:GetMetricData` |
| T8 | 03 | SR-07, SR-08 y SR-12 | R11–R13 | `CsvFormulaNeutralizationTest`, `XlsxStringCellTest`, `DownloadSignerTest`, auditoría |

## 4. Verificación
- **Comandos.** `python -X utf8 scripts/ci/validate_contracts.py`; `python -X utf8 contracts/harness/run.py`; `./mvnw -B -ntp verify`; `npm run lint && npm test && npm run e2e`.
- **Resultado esperado.** Todo verde; los ejemplos inválidos de `chart-spec` fallan por el motivo esperado.
- **Plan de QA de invariantes.** INV-09: el reporte se descarga con `ai_report_summary` apagado y con proveedor caído; INV-05: matriz rol × espacio para el resumen y `result_id` ajeno en `render_chart`; INV-15: el resumen y la narración descuentan del tope del espacio y respetan 429; resumen en caché no descuenta.
- **Filas de evidencia previstas.** EV del gráfico válido en PV-08 (dentro de «herramientas correctas»), del bloqueo por cifra no verificada (DLT-019), de SR-07 y SR-12 en `prod`.
- **Capturas previstas.** FIG de un gráfico del asistente (claro y oscuro), del resumen bloqueado con cifra marcada, de `/admin/ai` y de `/admin/costs` con proyección.

## 5. Antecedente en el prototipo
Consultado `.dev/referencias/mvp/` (lecciones B11–B13). El prototipo graficaba en el cliente con datos ya cargados y no tenía resumen verificado ni panel de uso. Se toma la idea de citar resultados por identificador; se corrige construyendo el gráfico en el servidor y validándolo contra un esquema. Del `frontend/` del MVP se reutilizan los componentes de gráficos de `features/asistente` y `features/costos`, adaptados (tipos generados, catálogo FE-96, tabla alternativa) y registrados en `.dev/policy/frontend_importados.csv`.

## 6. Riesgos
- Métrica de facturación no habilitada o con retraso de hasta 24 h: la vista lo declara con `as_of` y `basis`; [NO VERIFICADO] hasta LOTE-F4-03.
- El verificador puede marcar cifras correctas expresadas de otra forma («la mitad»): el *prompt* pide cifras explícitas; se mide la tasa de bloqueos en la evaluación.
- Regenerar el PDF al publicar duplica trabajo del *worker*; acotado por un resumen por reporte.
- Valores [SUPUESTO]: 3 regeneraciones por día, 60 hechos, caché de 30 días y de 1 h en costos.
