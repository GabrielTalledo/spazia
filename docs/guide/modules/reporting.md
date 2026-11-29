# Módulo `reporting`

**Estado.** F3: indicadores, patrones, calidad del dato, metas y exportación implementados (SPEC-015). Resumen de reportes con cifras verificadas y neutralización de exportaciones: LOTE-F4-03 (SPEC-020). Reportes PDF, Excel y CSV y boletines programados: LOTE-F3-02 (`internal/reports`, SPEC-014).

## 1. Responsabilidad
Calcula los indicadores del catálogo IND (02 §6), los patrones por variable, la calidad del dato por nodo, las estadísticas de reservas, las metas con semáforo y las exportaciones CSV y Excel. Qué no hace: no escribe en tablas de otros módulos ni usa clases de `internal` ajenas.

## 2. API
Sin API pública Java. Rutas REST (OpenAPI 1.6.0, etiqueta `reporting`):
- `internal/indicators`: `/spaces/{id}/indicators`, `/indicator-definitions`, `/indicator-comparison`, `/spaces/{id}/reservation-stats`, `/reservation-usage`, `/reservation-usage/weekly`; tarea RECALC del planificador.
- `internal/patterns`: `/spaces/{id}/patterns`.
- `internal/quality`: `/spaces/{id}/data-quality` y `/nodes/{id}/data-quality` (solo `admin`).
- `internal/goals`: `/spaces/{id}/indicator-goals[/{code}]`.
- `internal/exports`: `/spaces/{id}/export`.
- `internal/reports` (SPEC-014):
  - `/spaces/{id}/reports`: GET con cursor y POST, que devuelve 202 y deja el reporte en cola.
  - `/spaces/{id}/reports/{id}/download`: firma una URL de 15 min como máximo, con nombre y tipo de contenido fijados; 409 si el reporte no está listo; cada URL emitida se audita (`report.exported`).
  - Tareas REPORT y BULLETIN del planificador.
  - Generación en PDF, Excel o CSV con secciones elegibles, guardada en el depósito S3 privado (en memoria si no hay depósito).

- `internal/summary` (SPEC-020, FE-115, DLT-019): `/spaces/{id}/reports/{id}/summary` (GET y POST con `force` opcional) y `.../summary/publish`, para `operator` y `admin` con alcance. Una cifra que no sale de los hechos deja el resumen `blocked` y publicar responde 409; publicar rehace el archivo con la sección «Resumen»; hasta 3 regeneraciones por día y reporte. Con la IA apagada o caída el reporte sigue completo.

API pública Java (paquete raíz): el evento `ReportReady`; el puerto de narración `ReportNarrator` con `NarrationRequest`, `Narration` y `Fact`, que implementa `assistant` (sin implementación, la respuesta es `AI_DISABLED`); el puerto `DailyOpsReports` y el evento `DailyOpsReportsReady` del parte diario. Interfaz con nombre `reporting :: query` (`ReportingQuery`): indicador, rótulo y calidad del dato para las herramientas del asistente (T-12, T-14, T-15), sobre los mismos servicios que los reportes.

Dependencias permitidas: `shared`, `shared :: web`, `space`, `telemetry`, `occupancy`, `booking`, `alerting`, `devices`, `scheduling`.

## 3. Tablas
`indicator_day` (valores diarios; se guardan solo días cerrados con 24 h de margen para el dato tardío y dentro de los 90 días de retención de minutos) e `indicator_goal` (metas) y `report_summary` (un resumen por reporte). Lee en solo lectura `occupancy_*`, `reservation`, `calendar_slot`, `closure`, `alert`, `node*` y `reading_*` porque sus dueños no publican vista de consulta (desvío conocido, TODO(SPEC-015)).

## 4. Eventos
- Publica `shared.AuditRequested` al fijar o retirar una meta y al pedir y descargar un reporte y al generar o publicar su resumen.
- Publica `ReportReady` en la misma transacción que marca un reporte como listo. Es la marca durable previa al envío, y la ventana programada se avisa una sola vez. El correo lo envía `notification`.

## 5. Invariantes que protege
INV-03 (sin dato, nulo; IND-18 nunca se inventa), INV-09 (el reporte no depende de la IA), SR-07 (ningún texto exportado se evalúa como fórmula) e INV-05 (alcance por espacio: 404 si no es visible, 403 si está fuera de alcance, DLT-037).

## 6. Pruebas
`DailyIndicatorsTest` (cálculo de referencia y nulos), `PatternServiceTest` (granularidad y días insuficientes), `ReportingApiTest` (exportación igual a la fuente, reservas iguales al registro, metas 422, 403/404), `ReportApiTest` (CP-14: un aviso por ventana tras el reintento; la descarga da 409, 200 y 401) `ReportSummaryTest` (SPEC-020 R4 a R8, R12 y R13), `CsvFormulaNeutralizationTest` (R11), `ReportFactsHashTest` y `DownloadSignerTest`, las del parte diario (`DailyOpsReportTest`, `DailyOpsNarrationTest`, `DailyOpsIsolationTest`, `DailyOpsTaskSeedTest`) y `ModuleBoundariesTest` (CP-03).

## 7. Decisiones
D-02, D-17, RNF-22; SPEC-015 (supuestos de días mínimos y umbrales IUV).

## Preguntas de defensa
1. **¿Por qué un indicador sin datos es nulo y no cero?** INV-03: un cero afirmaría una medición que no existe. El contrato declara `number|null` y las fracciones calculadas llevan `x-never-missing`. Ver `DailyIndicatorsTest`.
2. **¿Por qué se guardan solo los días cerrados con 24 h de margen?** Para absorber el dato tardío del nodo; el día en curso se calcula al consultar y no se persiste.
3. **¿Cómo se evita enviar dos veces el aviso de un reporte?** `ReportReady` se publica en la misma transacción que marca el reporte como listo y la ventana programada se avisa una sola vez (`ReportApiTest`, CP-14).
4. **¿Por qué `reporting` lee tablas de otros módulos?** Porque sus dueños no publican una vista de consulta; es un desvío declarado en la especificación (TODO(SPEC-015)) y solo de lectura.

## F4 · Parte diario de operación (LOTE-F4-04, SPEC-021 R13 a R16, RF-28)
- **Qué hace.** La tarea global `DAILY_OPS_REPORT` (06:00 de America/Lima, sembrada por `V202611281500__scheduling_daily_ops_task`) llama a [`DailyOpsService.generate`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/reporting/internal/daily/DailyOpsService.java): un parte por espacio activo y fecha en `daily_ops_report` (UPSERT por espacio y fecha, purga a 90 días [SUPUESTO]). `DailyOpsFacts` arma hechos deterministas de ayer y de hoy; un dato ausente queda sin valor y marca el parte como parcial.
- **Narración opcional.** Se pide a `ReportNarrator` y se reutiliza mientras no cambie el hash de los hechos; un párrafo se conserva solo si todas sus cifras se verificaron (INV-09). Sin IA, el parte sale solo con hechos.
- **Aislamiento de fallas.** La falla de un espacio no detiene a los demás: se publica `DailyOpsReportsReady` con los partes listos (identificador de ejecución derivado de la fecha) y la ejecución termina con error para que el planificador la reintente. `notification` compone el correo con `DailyOpsReports`.
- **Rutas**: `GET /api/v1/spaces/{space_id}/daily-ops-reports[/{report_date}]` (`DailyOpsEndpoints`), para operador asignado y administrador.
- **Resumen del reporte** (`internal/summary`): `ReportFacts` ordena los hechos y calcula su hash sobre JSON canónico RFC 8785, que es la clave de la caché de narración.

Preguntas de defensa:
5. **¿Qué ocurre si falla el parte de un espacio?** Los demás se guardan y se anuncian; la ejecución queda fallida y el reintento repite el UPSERT sin duplicar filas (`DailyOpsIsolationTest`).
6. **¿Por qué los hechos se serializan en JSON canónico?** Para que el mismo contenido produzca siempre el mismo hash y la caché de narración no cobre dos veces lo mismo (`ReportFactsHashTest`).

## F4 · Hallazgos, conclusiones y recomendaciones verificados (LOTE-F4-08, FE-115)
- **Lectura por reglas.** `GET /api/v1/spaces/{space_id}/reports/{report_id}/insights` (`getReportInsights`, OpenAPI 1.14.0, `operator` y `admin` con alcance) devuelve un `ReportInsightSet` calculado por [`TemplateInsights`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/reporting/internal/summary/TemplateInsights.java): estado de cada meta y completitud de los datos (aviso si un indicador tiene menos del 95 % de días con dato [SUPUESTO]), sin modelo, sin costo y sin guardar; sirve con la IA apagada o caída (INV-09). No atribuye causas ni compara periodos. Responde 409 si el reporte no está listo o su tipo no admite resumen.
- **Puntos de la narración.** `Narration` suma `Insights` (puntos con los hechos que citan y `omittedCount`). En `assistant`, `InsightParser` omite y cuenta todo punto sin cita válida, con una cifra ausente de los hechos citados o que afirme causas o tendencias. `SummaryService` guarda los puntos en `report_summary.insights` (migración `V202611281910__reporting_summary_insights`, `jsonb` con `'{}'` por omisión), cambia los identificadores de hechos por sus rótulos legibles (`basis`) y, al publicar, añade al archivo los puntos rotulados «Hallazgo», «Conclusión» y «Recomendación».
- **Prueba.** `ReportSummaryTest.insightsAreVerifiedAndSurviveWithoutAi` (puntos verificados y lectura disponible sin IA).

Preguntas de defensa:
7. **¿Cómo se impide que una recomendación invente una causa?** El filtro de `InsightParser` descarta los puntos que afirman causas o tendencias o que citan cifras que no están en los hechos, y el conteo de omitidos queda visible. Ver [`Insights`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/reporting/Insights.java).
8. **¿Qué interpretación hay sin IA?** La lectura por reglas de `TemplateInsights`, que solo informa el estado de las metas y la completitud de los datos.

Código: `backend/src/main/java/pe/edu/pucp/tesis/spazia/reporting/`.