# Módulo `reporting`

**Estado.** F3: indicadores, patrones, calidad del dato, metas y exportación implementados (SPEC-015). Reportes PDF, Excel y CSV y boletines programados: LOTE-F3-02 (`internal/reports`, SPEC-014).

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
  - `/spaces/{id}/reports/{id}/download`: firma una URL de 15 min; 409 si el reporte no está listo.
  - Tareas REPORT y BULLETIN del planificador.
  - Generación en PDF, Excel o CSV con secciones elegibles, guardada en el depósito S3 privado (en memoria si no hay depósito).

API pública Java: el evento `ReportReady` (paquete raíz).

Dependencias permitidas: `shared`, `shared :: web`, `space`, `telemetry`, `occupancy`, `booking`, `alerting`, `devices`, `scheduling`.

## 3. Tablas
`indicator_day` (valores diarios; se guardan solo días cerrados con 24 h de margen para el dato tardío y dentro de los 90 días de retención de minutos) e `indicator_goal` (metas). Lee en solo lectura `occupancy_*`, `reservation`, `calendar_slot`, `closure`, `alert`, `node*` y `reading_*` porque sus dueños no publican vista de consulta (desvío conocido, TODO(SPEC-015)).

## 4. Eventos
- Publica `shared.AuditRequested` al fijar o retirar una meta y al pedir un reporte.
- Publica `ReportReady` en la misma transacción que marca un reporte como listo. Es la marca durable previa al envío, y la ventana programada se avisa una sola vez. El correo lo envía `notification`.

## 5. Invariantes que protege
INV-03 (sin dato, nulo; IND-18 nunca se inventa) e INV-05 (alcance por espacio: 404 si no es visible, 403 si está fuera de alcance, DLT-037).

## 6. Pruebas
`DailyIndicatorsTest` (cálculo de referencia y nulos), `PatternServiceTest` (granularidad y días insuficientes), `ReportingApiTest` (exportación igual a la fuente, reservas iguales al registro, metas 422, 403/404), `ReportApiTest` (CP-14: un aviso por ventana tras el reintento; la descarga da 409, 200 y 401) y `ModuleBoundariesTest` (CP-03).

## 7. Decisiones
D-02, D-17, RNF-22; SPEC-015 (supuestos de días mínimos y umbrales IUV).

## Preguntas de defensa
1. **¿Por qué un indicador sin datos es nulo y no cero?** INV-03: un cero afirmaría una medición que no existe. El contrato declara `number|null` y las fracciones calculadas llevan `x-never-missing`. Ver `DailyIndicatorsTest`.
2. **¿Por qué se guardan solo los días cerrados con 24 h de margen?** Para absorber el dato tardío del nodo; el día en curso se calcula al consultar y no se persiste.
3. **¿Cómo se evita enviar dos veces el aviso de un reporte?** `ReportReady` se publica en la misma transacción que marca el reporte como listo y la ventana programada se avisa una sola vez (`ReportApiTest`, CP-14).
4. **¿Por qué `reporting` lee tablas de otros módulos?** Porque sus dueños no publican una vista de consulta; es un desvío declarado en la especificación (TODO(SPEC-015)) y solo de lectura.

Código: `backend/src/main/java/pe/edu/pucp/tesis/spazia/reporting/`.