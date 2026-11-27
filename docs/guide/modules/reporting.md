# Módulo `reporting`

**Estado.** F3: indicadores, patrones, calidad del dato, metas y exportación implementados (SPEC-015). Reportes PDF y boletines: LOTE-F3-02 (`internal/reports`).

## 1. Responsabilidad
Calcula los indicadores del catálogo IND (02 §6), los patrones por variable, la calidad del dato por nodo, las estadísticas de reservas, las metas con semáforo y las exportaciones CSV y Excel. Qué no hace: no escribe en tablas de otros módulos ni usa clases de `internal` ajenas.

## 2. API
Sin API pública Java. Rutas REST (OpenAPI 1.6.0, etiqueta `reporting`):
- `internal/indicators`: `/spaces/{id}/indicators`, `/indicator-definitions`, `/indicator-comparison`, `/spaces/{id}/reservation-stats`, `/reservation-usage`, `/reservation-usage/weekly`; tarea RECALC del planificador.
- `internal/patterns`: `/spaces/{id}/patterns`.
- `internal/quality`: `/spaces/{id}/data-quality` y `/nodes/{id}/data-quality` (solo `admin`).
- `internal/goals`: `/spaces/{id}/indicator-goals[/{code}]`.
- `internal/exports`: `/spaces/{id}/export`.

Dependencias permitidas: `shared`, `shared :: web`, `space`, `telemetry`, `occupancy`, `booking`, `alerting`, `devices`, `scheduling`.

## 3. Tablas
`indicator_day` (valores diarios; se guardan solo días cerrados con 24 h de margen para el dato tardío y dentro de los 90 días de retención de minutos) e `indicator_goal` (metas). Lee en solo lectura `occupancy_*`, `reservation`, `calendar_slot`, `closure`, `alert`, `node*` y `reading_*` porque sus dueños no publican vista de consulta (desvío conocido, TODO(SPEC-015)).

## 4. Eventos
Publica `shared.AuditRequested` al fijar o retirar una meta.

## 5. Invariantes que protege
INV-03 (sin dato, nulo; IND-18 nunca se inventa) e INV-05 (alcance por espacio: 404 si no es visible, 403 si está fuera de alcance, DLT-037).

## 6. Pruebas
`DailyIndicatorsTest` (cálculo de referencia y nulos), `PatternServiceTest` (granularidad y días insuficientes), `ReportingApiTest` (exportación igual a la fuente, reservas iguales al registro, metas 422, 403/404) y `ModuleBoundariesTest` (CP-03).

## 7. Decisiones
D-02, D-17, RNF-22; SPEC-015 (supuestos de días mínimos y umbrales IUV).
