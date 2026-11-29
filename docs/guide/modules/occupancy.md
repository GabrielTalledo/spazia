# Módulo `occupancy`

**Estado.** Manejador de `occupancy`, nivel con histéresis y serie (F1); en F4, serie publicada para la API pública (LOTE-F4-05) y campañas de validación, confianza y calidad del conteo con sospecha de deriva (LOTE-F4-07, SPEC-024).

## 1. Responsabilidad
Conteos, agregados y nivel de ocupación con histéresis. Fuente: 03 §6. Qué no hace: no lee tablas de otro módulo ni usa clases de `internal` ajenas.

## 2. API
`occupancy/internal/OccupancyHandler` implementa `NodeMessageHandler` de `devices` para `kind = occupancy`. Cada conteo de una zona del espacio se inserta con AP-06 y la regla de 120 s (INV-02); una zona ajena se descarta con `schema_invalid` [SUPUESTO]; el modelo se resuelve con `ModelCatalog` (desconocido → nulo [SUPUESTO]). Si la fila se creó o reemplazó, se recalculan hora y día. API publicada: `PublicOccupancySeries` (media y máximo por hora o día, sumadas las zonas) y el evento `DriftSuspected`. Dependencias permitidas: `shared`, `shared :: web`, `space`, `devices`; la prueba de módulos (CP-03) falla ante una dependencia fuera de esa lista, un ciclo o un acceso a `internal` ajeno.

## 3. Tablas
`occupancy_count`, `occupancy_hour`, `occupancy_day` (data-model §3.4); SQL en `OccupancyStore`. Un conteo omitido (`skipped`/`error`) se guarda nulo, nunca 0, y no cuenta en `n_valid` (INV-03). `n_expected` = 60 por hora (3600 s / `vision.every_s` de 60 s, `spazia.ingest.vision-every-s`) [SUPUESTO hasta LOTE-F1-06]; el día suma las horas con conteos y guarda `peak_hour` local. Pruebas: `OccupancyIngestTest` (INV-02, INV-03, INV-18 con semilla fija).

### Serie y vista vigente
`GET /api/v1/spaces/{id}/occupancy/series`: misma regla de granularidad y de 500 puntos que `telemetry` (`shared.Lttb`), huecos nulos con `n_valid = 0`. `zone_id` es opcional: sin él se suman las zonas por instante (el máximo es la suma de los máximos, cota superior; `n_valid`/`n_expected` el mayor entre zonas). Misma caché (`shared.SeriesCache`, invalidada por `OccupancyHandler`) y `ETag`/304. La capacidad y los umbrales se leen con `SpaceDirectory.profile`, no con SQL. `OccupancyViewImpl` implementa `shared.OccupancyView` para que `telemetry` arme `/current` sin una arista nueva entre módulos. El módulo declara `shared :: web` para usar la fábrica de errores RFC 9457.

Un conteo que entra en medio de la serie (por ejemplo, un `backfill` intermedio) recalcula el nivel de los conteos posteriores de la zona hasta el primero que ya coincide; el ajuste es histórico y no publica `OccupancyLevelChanged`. Prueba: `OccupancyBackfillLevelTest`.

## 4. Eventos
Publica `OccupancyLevelChanged` solo ante un cambio real de nivel y `DriftSuspected` una vez por episodio de deriva. Consume `ValidationResultReceived` de `devices` con un `@EventListener` simple, en el mismo hilo y la misma transacción de la ingesta.

## 5. Invariantes que protege
El nivel no oscila ante ruido (histéresis); un conteo o una confianza sin dato es nulo, nunca 0 (INV-03); reenviar un conteo o una parte de validación no duplica (INV-02); el mensaje de validación no se borra de la cola si su proceso falla (INV-01); y no se guarda ninguna imagen (INV-07).

## 6. Pruebas
`OccupancyIngestTest`, `OccupancyLevelTest`, `OccupancySeriesTest`, `OccupancyBackfillLevelTest`, `ValidationCampaignIT`, `ValidationDeliveryIT`, `ValidationScoringTest`, `CountQualityJobIT`, `DriftDetectorTest` y `ModuleBoundariesTest` (CP-03).

## 7. Decisiones
D-02 (monolito modular), RNF-22 (fronteras verificadas); 03 §6. Dibujo de las dependencias: `docs/architecture/c4-components.md`.

> Contrato 1.4.0 (a0e443c): se añadió la serie de latidos y el nombre del nodo a las respuestas; este módulo cambió en consecuencia (ver a0e443c). Sin cambio de reglas ni de invariantes.

## 8. Validación y calidad del conteo (LOTE-F4-07, SPEC-024)
**Campañas** (FE-69). El administrador planifica sesiones sobre un nodo con conteo operativo y zonas publicadas; operador y administrador consultan. En cada sesión, el nodo cuenta durante una ventana y una persona registra su conteo manual.

```mermaid
flowchart LR
  P[Sesión programada] -->|ValidationRunner, cada 30 s| O[Orden run_validation_capture]
  O --> E[Nodo: partes numeradas]
  E -->|ingesta, kind validation| V[ValidationParts: sesión bloqueada]
  V -->|llegan todas| C[Capturada: media por zona]
  M[Conteo manual] --> S[ValidationScoring]
  C --> S
```

- Cada parte guarda solo sumas por zona; `ON CONFLICT (session_id, part) DO NOTHING` hace inocua la reentrega. Se excluyen las muestras omitidas o con error, y una versión de zonas distinta hace fallar la sesión.
- Métricas: error absoluto medio, error relativo medio (solo zonas con conteo manual mayor que 0) y cobertura. Sin conteo manual no hay métrica, y la campaña no extrapola.
- **Calidad diaria.** `CountQualityJob` (02:30 de America/Lima, sobre el día anterior) resume por espacio y zona en `count_quality_day`, con 1440 muestras esperadas; es idempotente.
- **Deriva.** `DriftDetector` la sospecha si la confianza de 7 días cae más de 0,10 respecto de los 7 días posteriores a la activación del modelo, o si la proporción de muestras correctas baja de 0,70 [SUPUESTO]. Es un indicio operativo, no una medida de exactitud.
- **Tablas:** `validation_campaign`, `validation_session`, `validation_session_part`, `count_quality_day` y `occupancy_count.confidence` (migraciones `V202611281310__occupancy_f4` y `V202611281710__occupancy_confidence_parts`).
- **Fronteras.** `occupancy` ya no consulta tablas de `devices`: la asignación vigente del nodo, su modelo, la etiqueta del modelo y las órdenes terminadas sin resultado se piden por `ValidationNodes`, y `CountQualityJob` registra `drift_suspected` por `NodeEventLog` dentro de su transacción. Así se cerró en LOTE-F4-07 la deuda anotada antes, que existía porque la prueba de módulos no ve los accesos por SQL.
- **Sesiones vencidas o fallidas.** `ValidationRunner` marca `expired` las sesiones enviadas cuyas órdenes terminaron sin resultado, según `ValidationNodes.endedWithoutResult`. Si una parte llega con otra versión de zonas, `ValidationParts` marca la sesión `failed` (acotada por `space_id`) y publica `AuditRequested` sin actor, que `audit` registra como acción del sistema con el motivo `zones_version_mismatch` y las versiones esperada y recibida (`ValidationCampaignIT`).
- La exactitud del conteo en campo no está medida [NO VERIFICADO].

## F5 · Consulta de capturas por minuto para `booking` (LOTE-F5-02, DPR-088 a)
- **Qué cambia.** `OccupancyQuery` (interfaz con nombre `occupancy :: query`) suma `spaceCountsPerMinute`, un método aditivo de solo lectura que devuelve las capturas por minuto de un espacio en un intervalo. `booking` lo usa para la liberación por ausencia (mediana de la ocupación en el margen, SPEC-025 R14) y para la asistencia de un evento (IND-18, R22).
- **Por qué.** Antes de la corrección, `booking` leía la tabla de conteos por SQL, un acceso que la prueba de módulos no detecta. Con el método publicado, la frontera también se respeta en los datos (constitución 9). `occupancy` no depende de `booking`, así que no se forma un ciclo.
- **Sin migración ni tabla nueva.** Las pruebas que lo ejercen son las de `booking` (`NoShowReleaseTest`, `EventRegistrationApiTest`) y `ModuleBoundariesTest`.

## F5 · Comparación de versiones del modelo (LOTE-F5-05, FE-71, SPEC-028 R8)
- **Qué hace.** `GET /api/v1/validation/model-comparison` (solo `admin`; hasta 20 campañas por consulta, `tolerance` opcional) devuelve, por versión del modelo, la exactitud del conteo con su intervalo de Wilson al 95 % y `n`. Una muestra es una zona de una sesión de validación con conteo automático y manual; es acierto si ambos difieren como máximo en la tolerancia. Campañas sin muestras comparables → 422; una campaña inexistente → 404.
- **Cuándo es comparable.** [`ModelComparison`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/occupancy/internal/comparison/ModelComparison.java) solo declara comparables las campañas del mismo espacio y la misma versión de zonas: comparar versiones del modelo sobre escenas distintas mezclaría el efecto del modelo con el de la escena.
- **Intervalo.** [`Wilson`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/occupancy/internal/comparison/Wilson.java) usa z = 1,959964 (04 §4.1). Se prefiere al intervalo normal porque con n pequeño o exactitud cercana a 0 o 1 este último sale del rango [0, 1] o se estrecha en exceso. `WilsonTest` lo contrasta con un valor de referencia calculado aparte.
- **Vista**: `frontend/src/features/models/Comparison.tsx`. La exactitud en campo sigue [NO VERIFICADO] hasta que haya campañas reales (LOTE-F5-08).

Pregunta de defensa: **¿Por qué el intervalo de Wilson y no el de Wald?** Con pocas sesiones de validación (n chico) el de Wald puede dar límites fuera de [0, 1] o un ancho nulo cuando todas las muestras aciertan; el de Wilson conserva una cobertura cercana al 95 % en esos casos. Ver `WilsonTest`.

## Preguntas de defensa
1. **¿Por qué el resultado de validación se procesa dentro de la ingesta?** Así el mensaje solo se borra de la cola si el resultado quedó confirmado; si falla, se reentrega (INV-01, INV-02) sin depender de un reenvío de eventos. Ver [`ValidationRunner`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/occupancy/internal/validation/ValidationRunner.java) y [`ValidationDeliveryIT`](../../../backend/src/test/java/pe/edu/pucp/tesis/spazia/occupancy/internal/validation/ValidationDeliveryIT.java).
2. **¿Qué pasa si una parte llega dos veces o desordenada?** La clave `(session_id, part)` descarta la repetida y la sesión se completa cuando están todas, sin importar el orden. Ver [`ValidationParts`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/occupancy/internal/validation/ValidationParts.java).
3. **¿Por qué no se estima el error de las sesiones sin conteo manual?** Sería una cifra inventada; la cobertura declara cuántas sesiones sustentan la métrica. Ver [`ValidationScoring`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/occupancy/internal/validation/ValidationScoring.java) y [`ValidationScoringTest`](../../../backend/src/test/java/pe/edu/pucp/tesis/spazia/occupancy/internal/validation/ValidationScoringTest.java).
4. **¿La deriva demuestra que el modelo empeoró?** No: una caída de confianza puede deberse a la luz o al encuadre. Solo avisa para revisar y validar con conteo manual. Ver [`DriftDetector`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/occupancy/internal/quality/DriftDetector.java) y [`DriftDetectorTest`](../../../backend/src/test/java/pe/edu/pucp/tesis/spazia/occupancy/internal/quality/DriftDetectorTest.java).
5. **¿Qué publica la API pública sobre ocupación?** Solo horas y días consolidados con su número de muestras; los huecos son nulos. Ver [`PublicOccupancySeries`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/occupancy/PublicOccupancySeries.java).
6. **¿Queda rastro de una sesión de validación que falló sola?** Sí: la falla por versión de zonas se audita como acción del sistema, con la versión esperada y la recibida, en la misma transacción que cambia el estado. Ver [`ValidationParts`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/occupancy/internal/validation/ValidationParts.java) y [`ValidationCampaignIT`](../../../backend/src/test/java/pe/edu/pucp/tesis/spazia/occupancy/internal/validation/ValidationCampaignIT.java).
7. **¿Cómo lee `booking` la ocupación sin romper la frontera?** Por `OccupancyQuery.spaceCountsPerMinute`, publicado en `occupancy :: query`; `booking` no toca tablas de `occupancy`. Ver [`OccupancyQuery`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/occupancy/api/query/OccupancyQuery.java).
