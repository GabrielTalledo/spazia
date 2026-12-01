# Módulo `reporting`

**Estado.** F3: indicadores, patrones, calidad del dato, metas y exportación implementados (SPEC-015). Resumen de reportes con cifras verificadas y neutralización de exportaciones: LOTE-F4-03 (SPEC-020). Reportes PDF, Excel y CSV y boletines programados: LOTE-F3-02 (`internal/reports`, SPEC-014). Datos abiertos con supresión k-anónima: LOTE-F5-03 (`internal/opendata`, ADR-0029).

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

Interfaz con nombre `reporting :: api` (F5): `OpenData`, que declara `integration`, y `Anomalies`, que declara `assistant` (LOTE-F5-05).

## 3. Tablas
`indicator_day` (valores diarios; se guardan solo días cerrados con 24 h de margen para el dato tardío y dentro de los 90 días de retención de minutos) e `indicator_goal` (metas) y `report_summary` (un resumen por reporte). Desde F5, `open_dataset` y `open_dataset_space` (definiciones de datos abiertos). Lee en solo lectura `occupancy_*`, `reservation`, `calendar_slot`, `closure`, `alert`, `node*` y `reading_*` porque sus dueños no publican vista de consulta (desvío conocido, TODO(SPEC-015)).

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

## F5 · Datos abiertos (LOTE-F5-03, FE-90, SPEC-030 R17 y R18, ADR-0029)
- **Qué hace.** El `admin` define conjuntos de datos abiertos sobre espacios con datos públicos: tipo (ocupación o ambiente), variables, granularidad de 1 h o más, periodo y umbral k (5 por omisión, nunca menor; `spazia.open-data.k-anonymity`). El ciclo es borrador, publicado y retirado; un conjunto retirado no se republica [SUPUESTO] y cada cambio pide auditoría. Para un mismo espacio y tipo solo se admite una granularidad publicada [SUPUESTO de ADR-0029; dos granularidades responden 422], lo que evita restar dos conjuntos para recuperar una celda suprimida.
- **Rutas de administración** (`OpenDatasetController`, solo `admin`, 30 escrituras por minuto y persona, DLT-028): `GET|POST /api/v1/open-data/datasets`, `GET|PATCH /api/v1/open-data/datasets/{dataset_id}`. Un cuerpo con granularidad menor que 1 h o k menor que 5 responde 400.
- **Tablas.** `open_dataset` y `open_dataset_space` (migración `V202611291020__reporting_f5`, fijada por LOTE-F5-01). Solo guardan definiciones: las filas se calculan al consultar desde los agregados por hora o día y nunca se copian.
- **Supresión.** [`Suppression`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/reporting/internal/opendata/Suppression.java) es la regla única: en ocupación se suprime una media o un máximo mayor que 0 y menor que k, y el 0 se publica; en ambiente se suprime la hora con menos de k minutos con dato, contados en `reading_minute`, porque `reading_hour.n` cuenta muestras y no minutos. La celda suprimida sale con `value`, `min`, `max` y `n` nulos y `suppressed = true`.
- **Puerto hacia `integration`.** `reporting.api.OpenData` crece de forma aditiva (`publishedCards()`, `card(slug)`, `rows(slug, from, to, cursor, limit)` y los registros `DatasetCard`, `SpaceRef`, `Row`, `RowPage`; DPR-089). Lo implementa `PublishedDatasets`, que solo expone lo publicado y entrega las filas ya suprimidas, de modo que ningún consumidor puede saltarse la regla. `district` sale nulo porque `space` no lo registra; el contrato lo admite.
- **Pruebas.** `OpenDatasetRowsTest` (ninguna fila con granularidad menor que 1 h ni celda bajo k; cero publicado) y, en `integration`, `OpenDataPublicApiTest`. Vista: `frontend/src/features/opendata/`.

```mermaid
flowchart LR
  A[admin publica conjunto] --> D[(open_dataset)]
  H[(agregados por hora o día)] --> R[OpenDatasetRows]
  D --> R --> S[Suppression k] --> P[OpenData.rows] --> I[integration: API pública]
```

Preguntas de defensa:
9. **¿Por qué la supresión vive en `reporting` y no en la API pública?** Para que exista un solo lugar que la aplique: el puerto `OpenData` solo entrega filas ya suprimidas, así que ni la API pública ni un consumidor futuro pueden omitirla. Ver [`PublishedDatasets`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/reporting/internal/opendata/PublishedDatasets.java).
10. **¿Por qué se publica el cero de ocupación?** Un cero no señala a ninguna persona; lo que permitiría reconocer a alguien es un conteo pequeño entre 1 y k − 1 (ADR-0029).
11. **¿Por qué en ambiente se cuentan minutos y no `reading_hour.n`?** Porque `n` cuenta muestras (varias por minuto) y sobrestimaría la cobertura: una hora con pocos minutos de dato pasaría el umbral. Ver [`OpenDatasetRowsTest`](../../../backend/src/test/java/pe/edu/pucp/tesis/spazia/reporting/internal/opendata/OpenDatasetRowsTest.java).
12. **¿Por qué una sola granularidad por espacio y tipo?** Con dos granularidades publicadas, restar la serie fina de la gruesa podría reconstruir una celda suprimida (ataque de diferenciación). ADR-0029 reconoce el límite: la privacidad diferencial daría una garantía formal, pero se prefirió la explicabilidad de la supresión simple.

## F5 · Análisis: anomalías, pronóstico referencial e IUV frente al pronóstico externo (LOTE-F5-05, SPEC-028 R1 a R7)
Ninguna de estas funciones usa el modelo de lenguaje ni aprendizaje automático (02 §7.3, D-31): son reglas fijas o estadística descriptiva, explicables con una línea de cálculo. Rutas en OpenAPI 1.17.0; `operator` en sus espacios y `admin` en todos (DLT-037: invisible → 404, fuera de ámbito → 403).

- **Anomalías** (`internal/anomaly`, FE-78, RF-24). [`AnomalyEngine`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/reporting/internal/anomaly/AnomalyEngine.java) aplica tres reglas sobre las medias por minuto de cada variable: valor imposible (fuera del rango válido de `variable_catalog`), salto brusco (cambio entre dos minutos seguidos mayor que un umbral por variable: 3 °C, 10 puntos de humedad, 3 de IUV [SUPUESTO]) y desvío de la mediana de la misma hora de la semana, medido con la desviación absoluta mediana (MAD): puntaje robusto `0,6745·|x − mediana| / max(MAD, piso)` ≥ 3,5 [SUPUESTO, `spazia.anomalies.robust-score-threshold`]. La línea base son los 28 días previos, y una hora de la semana solo cuenta si tiene datos de 3 días distintos o más. Los minutos seguidos que incumplen la misma regla forman un solo episodio, descrito por su peor minuto con valor observado, referencia y umbral.
- **Tarea diaria.** `AnomalyScanHandler` atiende `anomaly_scan` (02:00 de America/Lima, sembrada por `scheduling/V202611292140`): revisa el día anterior de cada espacio activo y guarda los episodios en `anomaly`; la unicidad de la tabla evita duplicados en un reintento, y la falla de un espacio no detiene a los demás. Purga a los 400 días [SUPUESTO]. `GET /api/v1/spaces/{space_id}/anomalies` lee lo guardado y calcula el día en curso sin persistirlo (rango máximo de 400 días; sin fechas, los últimos 7).
- **Un solo cálculo para la API y el asistente.** `AnomalyService` implementa `reporting.api.Anomalies`, por donde lee la herramienta T-17 `find_anomalies`: la persona y el asistente ven los mismos episodios con el mismo texto (`AnomalyTexts`).
- **Pronóstico referencial** (`internal/forecast`, FE-77). [`Forecasting`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/reporting/internal/forecast/Forecasting.java) toma, para cada hora de la fecha pedida (mañana por omisión, hasta 7 días adelante), la mediana de ocupación e IUV de la misma hora y día de semana en las 8 semanas previas. Exige 28 días con datos y 4 muestras del mismo día de semana; si no, responde `available = false` con `reason = insufficient_history` y la cuenta de días, sin valores (INV-03). Toda respuesta lleva el rótulo «Referencial, no confiable» (`GET /api/v1/spaces/{space_id}/forecast`).
- **IUV medido frente al pronóstico externo** (`internal/uvi`, FE-49). `GET /api/v1/spaces/{space_id}/uvi-comparison` compara el máximo medido de cada hora con la serie externa. `UviForecasts` consulta la fuente fuera de toda transacción, con 3 s de espera como máximo, y guarda la copia 6 h en `official_uvi_forecast` (purga a los 30 días). Si la fuente falla, la respuesta es 200 con la serie medida sola y sin aviso de error; nunca se muestra una copia vencida.
- **Decisión:** la fuente por omisión es `senamhi`, pero hoy no ofrece un servicio legible por máquina (`docs/research/F5-fuentes.md`), así que sin `spazia.uvi.url` no aporta serie. El respaldo `fallback` usa Open-Meteo (CC BY 4.0), rotulado como no oficial (`official_available = false`), y se corre una hora porque esa fuente publica la media de la hora anterior (la hora 23 queda sin dato). Motivo: DPR-077 admite un respaldo rotulado. Los términos de uso de Open-Meteo quedan [NO VERIFICADO]; la prueba con la fuente real queda para LOTE-F5-08.
- **Decisión:** las coordenadas viajan a la fuente externa con dos decimales (cerca de 1 km) y sin ningún dato personal. Motivo: basta para el pronóstico y reduce lo que se revela de la ubicación.
- **Comparación de versiones del modelo** (FE-71): vive en `occupancy` (ver [`occupancy.md`](occupancy.md) § F5 · Comparación); la vista de análisis la muestra junto a lo anterior.
- **Tablas** (migración `reporting/V202611291020`, LOTE-F5-01): `anomaly` y `official_uvi_forecast` (clave espacio, fecha y hora).
- **Pruebas**: `AnomalyEngineTest` (una anomalía sembrada por regla: 3 detectadas y 0 falsas), `ForecastingTest` (27 días → no disponible; 28 → disponible), `HttpUviSourceTest` (fuente caída o lenta) y `AnalysisApiTest` (rutas, alcance y 200 sin serie externa).
- **Vista**: `frontend/src/features/analysis/` (anomalías con su regla y referencia, perfil horario, pronóstico rotulado u oculto e IUV frente al externo).

```mermaid
flowchart LR
  RM[(medias por minuto)] --> E[AnomalyEngine<br/>3 reglas]
  T[anomaly_scan 02:00] --> E --> A[(anomaly)]
  A --> S[AnomalyService]
  S --> R1[GET /anomalies]
  S --> P[reporting.api.Anomalies] --> T17[T-17 find_anomalies]
  H[(agregados por hora)] --> F[Forecasting<br/>mediana de 8 semanas] --> R2[GET /forecast]
  X[fuente externa, ≤ 3 s] --> U[UviForecasts] --> C[(official_uvi_forecast, 6 h)] --> R3[GET /uvi-comparison]
```
El diagrama muestra que las anomalías tienen un solo cálculo, compartido por la ruta y el asistente, y que la fuente externa de IUV queda aislada detrás de una copia con vencimiento.

Preguntas de defensa:
13. **¿Por qué mediana y MAD y no media y desviación estándar?** Porque la media y la desviación se contaminan con las mismas anomalías que se buscan; la mediana y la MAD resisten hasta la mitad de valores atípicos. El factor 0,6745 hace el puntaje comparable con un puntaje z en datos normales. Ver [`AnomalyEngine`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/reporting/internal/anomaly/AnomalyEngine.java) y `AnomalyEngineTest`.
14. **¿Por qué no se usa aprendizaje automático?** D-31: con pocas semanas de datos por espacio, un modelo entrenado no sería validable; las reglas se explican a un operador y cada anomalía muestra la regla y la referencia que la dispararon.
15. **¿Qué pasa con menos de cuatro semanas de datos?** El pronóstico no se calcula: responde `available = false` con la cuenta de días, y la interfaz lo oculta en lugar de mostrar una cifra débil (INV-03). Ver [`Forecasting`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/reporting/internal/forecast/Forecasting.java) y `ForecastingTest`.
16. **¿Qué ocurre si la fuente externa de IUV está caída?** La comparación se omite sin error: 200 con la serie medida sola, sin traza en la interfaz y sin copia vencida. La consulta va fuera de la transacción y con 3 s de tope para no retener conexiones de la base. Ver [`UviForecasts`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/reporting/internal/uvi/UviForecasts.java) y `HttpUviSourceTest`.

Código: `backend/src/main/java/pe/edu/pucp/tesis/spazia/reporting/`.

## F5 · Cimientos (LOTE-F5-01)
La migración [`V202611291020`](../../../backend/src/main/resources/db/migration/reporting/V202611291020__reporting_f5.sql) crea `anomaly`, la copia del pronóstico externo de IUV y los conjuntos de datos abiertos, con sus procedimientos de purga. El lote publica [`Anomalies`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/reporting/api/Anomalies.java) (la API y el asistente leen la misma lista) y [`OpenData`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/reporting/api/OpenData.java) (solo agregados con supresión de celdas pequeñas, ADR-0029).

## CAMBIO-019 · Tablero de desempeño de alarmas (mejora 3)
**Justificación.** Un sistema de alarmas que suena demasiado o se atiende tarde deja de usarse; el operador y el administrador necesitan verlo por espacio y periodo.
**Qué muestra.** Alarmas por hora; tiempo medio hasta reconocer y hasta cerrar; serie diaria; las 10 reglas que más suenan; reglas intermitentes (3 o más aperturas de la misma regla en 1 min) y alarmas abiertas más de 24 h. `GET /api/v1/spaces/{space_id}/alarm-performance` (7 días por omisión, 92 como máximo; la vista ofrece 7, 30 y 90). Cifras CALCULADO sobre las alertas registradas.
**Media y mediana.** El contrato pide medias; IND-20 (mediana y percentil 90, semanal) e IND-21 (mediana por regla) usan medianas diarias en el cálculo de indicadores. El tablero las complementa: no reemplaza ni cambia IND-19, IND-20 ni IND-21. Una media es sensible a un episodio muy largo.
**Técnicas y tecnologías.** Cálculo puro en [`AlarmStats`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/reporting/internal/alarms/AlarmStats.java); lectura SQL de `alert` y `alert_rule` en [`AlarmPerformanceController`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/reporting/internal/alarms/AlarmPerformanceController.java) (mismo desvío declarado que los demás informes); React. Sin tablas, índices ni eventos nuevos. Invariantes: solo lectura y alcance por espacio (operador y administrador).
**Marcos y criterios de diseño.** Se usan como orientación; no se declara conformidad.

| Marco | Aplicación en el tablero | Fuente |
|---|---|---|
| ANSI/ISA-18.2-2016, §16 (supervisión del sistema de alarmas) | Tasa, intermitentes, abiertas y reglas más frecuentes | https://webstore.ansi.org/standards/isa/ansiisa182016 (apartado y vigencia [NO VERIFICADO]) |
| EEMUA 191 | Referencia de cerca de 1 alarma cada 10 min por operador (6 por hora), comparada con la tasa del espacio (supuesto: un operador por espacio) | [NO VERIFICADO] |
| ANSI/ISA-101.01 | El color se reserva para lo que excede la referencia | [NO VERIFICADO] |
| ISO 9241-112 | Cada cifra con rótulo, periodo, unidad y tamaño de muestra | [NO VERIFICADO] |
| ISO/IEC 30141 | El tablero está en la capa de aplicación y consume registros derivados de la telemetría | [NO VERIFICADO] |
| ISO 37120 e ISO 37122:2019 | Indicadores con definición y periodo explícitos; no son indicadores de ciudad normalizados | [NO VERIFICADO] |
| S. Few, *Information Dashboard Design* (referencia académica) | Cifras principales arriba, gráficos compactos y sin adornos | [NO VERIFICADO] |

**Indicadores.** IND-19, IND-20 e IND-21: complementados, CALCULADO.

```mermaid
flowchart LR
  A[Espacio y periodo] --> B[Leer alertas y reglas]
  B --> C[Cálculo sin guardar]
  C --> D[Cifras, serie, reglas, intermitentes y abiertas]
```

**Configuración.** Ninguna. Consola de operación > «Desempeño de alarmas» > elegir espacio y periodo.

**Preguntas de defensa.**
1. **¿Por qué media y no mediana?** Es lo que fija el contrato de la vista; la mediana sigue en el catálogo de indicadores.
2. **¿La referencia de EEMUA 191 aplica a un espacio recreativo?** Proviene de la industria de procesos y se usa como orientación; no es un criterio de aceptación.
3. **¿Cuándo es intermitente una regla?** Cuando abre 3 o más veces en 60 s; la fila muestra su ventana más cargada ([`AlarmStatsTest`](../../../backend/src/test/java/pe/edu/pucp/tesis/spazia/reporting/internal/alarms/AlarmStatsTest.java)).
4. **¿Cuenta las alarmas abiertas antes del periodo?** Sí en «abiertas mucho tiempo» (sin cerrar al final del periodo); las demás cifras usan las abiertas dentro del periodo.

## CAMBIO-022 · Análisis que ayuda a decidir
**Justificación.** La vista mostraba datos sin decir qué mirar primero. Ahora va de lo general al detalle: resumen, hallazgos, bloques y, al señalar un gráfico, el valor exacto.

**Rutas** (OpenAPI 1.25.0; `operator` en sus espacios y `admin` en todos):
- `GET /api/v1/spaces/{space_id}/analysis?from&to`: series por hora, resumen de cada día, episodios, horario y ocupación según las condiciones; 7 días por omisión y 31 como máximo (400 por una fecha mal escrita, 422 por un periodo inválido). El periodo anterior se pide por la misma ruta.
- `GET|PUT /api/v1/spaces/{space_id}/analysis-thresholds`: umbral de cada condición con su origen (referencia, regla de alerta o propio). Solo se guarda lo que no es referencia, en `analysis_threshold` (migración `V202612011000`), y el cambio queda en la auditoría. No modifica ninguna regla de alerta; el menor umbral de las reglas activas se lee con `AlertQuery.lowestAboveThresholds`.

**Reparto del cálculo.** El núcleo trabaja sobre valores por minuto ([`AnalysisCalculator`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/reporting/internal/analysis/AnalysisCalculator.java), funciones puras): minutos sobre el umbral, rachas, categorías, saltos, dosis UV (SED = suma del índice UV de cada minuto × 0,015, CALCULADO, orientativo) y episodios. Una falta de dato de 5 min o menos no corta una racha; un minuto medido bajo el umbral sí. La web calcula el perfil de 24 h (mediana y P10–P90), el punto de rocío, las relaciones, los hallazgos y «Para decidir» con reglas fijas, sin modelo de lenguaje.

**Mínimos para afirmar** (DPR-137, SUPUESTO): día suficiente con 70 % de los minutos esperados; tendencia con 7 días suficientes; relación con 30 horas pareadas; franja semanal repetida en 3 semanas. Con menos, la vista lo dice y no afirma. Un dato que falta nunca vale cero.

**Vista** (`frontend/src/features/analysis/`): periodo, comparación, selector de variables y cobertura; resumen, hallazgos, episodios, días destacados, calendario, exposición, perfil, variabilidad, ocupación, relaciones y decisiones; anomalías, pronóstico y UV oficial se conservan. El cursor marca la misma hora o instante en los gráficos de un grupo, con ratón, toque y flechas del teclado. Cada bloque muestra su umbral y su origen.

```mermaid
flowchart LR
  M[(medias por minuto y conteos)] --> C[AnalysisCalculator]
  U[(analysis_threshold)] --> C
  AR[reglas de alerta, solo lectura] --> C
  C --> API[GET /analysis] --> W[Web: perfil, hallazgos y decisiones]
```
El diagrama muestra que los umbrales del análisis entran al cálculo sin tocar las alertas.

**Preguntas de defensa.**
17. **¿Por qué los umbrales del análisis no son los de las alertas?** Una alerta pide actuar ahora y el análisis compara periodos; cambiar un umbral para estudiar no debe hacer sonar ni callar alarmas.
18. **¿Cómo se evita sacar conclusiones con pocos datos?** Con los mínimos declarados: bajo ellos solo se describe lo observado ([`SpaceAnalysisTest`](../../../backend/src/test/java/pe/edu/pucp/tesis/spazia/reporting/SpaceAnalysisTest.java) y las pruebas de `insights/`).
19. **¿Una relación fuerte demuestra causa?** No; la vista muestra fuerza, número de horas y esa advertencia.
