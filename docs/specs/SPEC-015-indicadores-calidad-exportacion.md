# SPEC-015 · Indicadores, patrones, calidad del dato, metas y exportación

| Campo | Valor |
|---|---|
| **Fase** | F3 |
| **Estado** | implementada |
| **FE** | FE-12 · FE-46 · FE-47 · FE-48 · FE-76 · FE-86 · FE-111 |
| **RF** | RF-15 |
| **RNF** | RNF-01 · RNF-05 · RNF-08 · RNF-09 |
| **D** | D-05 · D-17 |
| **INV** | INV-03 · INV-05 |
| **PV/CP** | CP-09 · CP-24 |
| **SD** | SD-09 (tarea RECALC) |
| **Deltas activos** | DLT-036 · DLT-037 |
| **Fuentes leídas íntegras** | 02 §6 (catálogo IND), contrato de LOTE-F3-03, OpenAPI 1.6.0 (etiqueta `reporting`) |

## 1. Requisitos

**Historias por rol.** Como `user`, quiero ver el IUV, la temperatura y la ocupación típica de mi espacio para elegir horario. Como `operator`, quiero indicadores, comparación entre mis espacios, calidad del dato por nodo, metas con semáforo y archivos CSV o Excel para decidir y rendir cuentas. Como `admin`, quiero además la calidad de cualquier nodo.

- **R1.** Cuando se piden indicadores, el sistema debe servir el catálogo IND (IND-01 a 26 y 30) con su definición visible y valores diarios con completitud; sin dato, nulo (INV-03). IND-18 no tiene fuente (inscritos de eventos, F5) y nunca se calcula.
- **R2.** Cuando se piden series o patrones sin granularidad, el sistema debe usar minuto hasta 48 h, hora hasta 31 días y día después; una pedida más gruesa se respeta, una más fina no.
- **R3.** Cuando un patrón no alcanza su mínimo de días con dato, el sistema debe devolver las celdas con `sufficient = false` y `min_days`.
- **R4.** Cuando se pide la calidad de un nodo, el sistema debe dar completitud, edad p50/p95, huecos y latencia por salto en 6 h, 24 h o 7 días.
- **R5.** Cuando se piden estadísticas de reservas, los conteos deben ser iguales al registro; la persona usuaria solo ve las suyas.
- **R6.** Cuando se fija una meta, el sistema debe validar el orden de umbrales según el sentido (422) y mostrar el semáforo del último valor.
- **R7.** Cuando se exporta, el archivo debe sumar lo mismo que la tabla fuente en `[from, to)`; por encima del tope `spazia.reports.export-max-rows` (ADR-0015: 200 000, también como valor por omisión), 422 con el máximo.

**Criterios de aceptación.** R1: `DailyIndicatorsTest` contra un cálculo de referencia independiente y con nulos sin dato. R2 y R3: `PatternServiceTest`. R5, R6 y R7: `ReportingApiTest` (CSV y Excel igual a `reading_minute`, `by_state` igual al `GROUP BY` del registro, 422 de metas, 403/404).

**Fuera de alcance.** Reportes PDF, boletines y reportes programados (LOTE-F3-02, `reporting/internal/reports`); vistas web (pista B).

## 2. Diseño

- **Contratos.** OpenAPI 1.6.0 sin cambios: `/spaces/{id}/indicators`, `/indicator-definitions`, `/indicator-comparison`, `/spaces/{id}/patterns`, `/spaces/{id}/data-quality`, `/nodes/{id}/data-quality`, `/spaces/{id}/reservation-stats`, `/reservation-usage`, `/reservation-usage/weekly`, `/indicator-goals[/{code}]`, `/spaces/{id}/export`.
- **Módulos.** `reporting/internal/{indicators, patterns, quality, goals, exports}`. Dependencias: `shared`, `shared :: web`, `space`, `telemetry`, `occupancy`, `booking`, `alerting`, `devices`, `scheduling`.
- **Datos.** `indicator_day` guarda solo días cerrados con 24 h de margen para el dato tardío (RNF-08) y dentro de la retención de minutos (90 días); hoy se calcula en vivo. RECALC reescribe los últimos días (parámetro `days`, 3 por omisión, máximo 90). `RecalcHandler` (`reporting/internal/indicators`) es el único manejador de `TaskType.RECALC`: el motor no admite dos para el mismo tipo, así que el lote 02 (reportes) debe reutilizarlo (programando tareas RECALC o llamando a `IndicatorService.recalc`) y no registrar otro. Índices de lectura por espacio y fecha: `ix_reservation_space_start` y `ix_alert_space_opened` (migraciones aditivas de `booking` y `alerting`). `indicator_goal` con upsert.
- **Desvío conocido de fronteras.** Las series ambientales se leen por `ReadingsView` y `SpaceDirectory`; conteos, reservas, cierres, alertas, latidos y asignaciones se leen en solo lectura de las tablas de sus dueños porque no publican vista de consulta. TODO(SPEC-015): sustituir por vistas públicas de `occupancy`, `booking`, `alerting` y `devices`.
- **Eventos.** Publica `shared.AuditRequested` al fijar o retirar una meta.
- **Seguridad.** `SpaceAccessPolicy` decide 404 (no visible) o 403 (fuera de alcance o de rol); rutas globales: comparación para el personal (alcance intersecado en silencio), calidad por nodo solo `admin`.
- **Supuestos.** [SUPUESTO] días mínimos: perfil horario 7, día × hora 28, día de semana 14, semana 21. [SUPUESTO] umbrales IUV 6 (alto) y 8 (muy alto, IND-11/12). Latencia del borde y de escritura: nulas hasta que exista una marca por salto.

## 3. Tareas

| N.º | Tarea | Cubre | Prueba clave |
|---|---|---|---|
| T1 | Catálogo, cálculo diario y persistencia | R1 | `DailyIndicatorsTest` |
| T2 | Granularidad y patrones | R2, R3 | `PatternServiceTest` |
| T3 | Calidad por nodo | R4 | revisión de contrato |
| T4 | Reservas: estadísticas y uso | R5 | `ReportingApiTest` |
| T5 | Metas y semáforo | R6 | `ReportingApiTest` |
| T6 | Exportación CSV y Excel | R7 | `ReportingApiTest` |

## 4. Verificación

- **Comandos.** `./mvnw -B -ntp verify` en `backend/`; `python -X utf8 tools/verify/verify.py quick`.
- **Resultado esperado.** Verde, con `ModuleBoundariesTest` en verde.
- **Filas de evidencia previstas.** EV de CP-09 y CP-24 en la nube (LOTE-F3-08).

## 5. Antecedente en el prototipo

Sin código reutilizado; el catálogo sale de 02 §6.

## 6. Riesgos

- Faltan índices `reservation (space_id, starts_at)` y `alert (space_id, opened_at)`: las consultas usan el índice por usuario o recorren el espacio; se proponen en un lote de migraciones.
- El primer pedido de un rango largo calcula y guarda los días que faltan; RECALC diario lo evita.
