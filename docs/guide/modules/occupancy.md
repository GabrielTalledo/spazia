# Módulo `occupancy`

**Estado.** Manejador de `occupancy` implementado (LOTE-F1-04, SPEC-006 R12); nivel con histéresis y serie con caché y `ETag` (LOTE-F1-05).

## 1. Responsabilidad
Conteos, agregados y nivel de ocupación con histéresis. Fuente: 03 §6. Qué no hace: no lee tablas de otro módulo ni usa clases de `internal` ajenas.

## 2. API
Sin API pública propia: `occupancy/internal/OccupancyHandler` implementa `NodeMessageHandler` de `devices` para `kind = occupancy`. Cada conteo de una zona del espacio se inserta con AP-06 y la regla de 120 s (INV-02); una zona ajena se descarta con `schema_invalid` [SUPUESTO]; el modelo se resuelve con `ModelCatalog` (desconocido → nulo [SUPUESTO]). Si la fila se creó o reemplazó, se recalculan hora y día. Dependencias permitidas, declaradas con `@ApplicationModule(allowedDependencies = …)`: `shared`, `space`, `devices`. La prueba de módulos (CP-03) falla ante una dependencia fuera de esa lista, un ciclo o un acceso a `internal` ajeno.

## 3. Tablas
`occupancy_count`, `occupancy_hour`, `occupancy_day` (data-model §3.4); SQL en `OccupancyStore`. Un conteo omitido (`skipped`/`error`) se guarda nulo, nunca 0, y no cuenta en `n_valid` (INV-03). `n_expected` = 60 por hora (3600 s / `vision.every_s` de 60 s, `spazia.ingest.vision-every-s`) [SUPUESTO hasta LOTE-F1-06]; el día suma las horas con conteos y guarda `peak_hour` local. Pruebas: `OccupancyIngestTest` (INV-02, INV-03, INV-18 con semilla fija).

### Serie y vista vigente
`GET /api/v1/spaces/{id}/occupancy/series`: misma regla de granularidad y de 500 puntos que `telemetry` (`shared.Lttb`), huecos nulos con `n_valid = 0`. `zone_id` es opcional: sin él se suman las zonas por instante (el máximo es la suma de los máximos, cota superior; `n_valid`/`n_expected` el mayor entre zonas). Misma caché (`shared.SeriesCache`, invalidada por `OccupancyHandler`) y `ETag`/304. La capacidad y los umbrales se leen con `SpaceDirectory.profile`, no con SQL. `OccupancyViewImpl` implementa `shared.OccupancyView` para que `telemetry` arme `/current` sin una arista nueva entre módulos. El módulo declara `shared :: web` para usar la fábrica de errores RFC 9457.

Un conteo que entra en medio de la serie (por ejemplo, un `backfill` intermedio) recalcula el nivel de los conteos posteriores de la zona hasta el primero que ya coincide; el ajuste es histórico y no publica `OccupancyLevelChanged`. Prueba: `OccupancyBackfillLevelTest`.

## 4. Eventos
Publica `OccupancyLevelChanged` solo ante un cambio real de nivel; no consume. Las relaciones previstas están en `docs/architecture/c4-components.md`.

## 5. Invariantes que protegerá
Protegerá que el nivel no oscile ante ruido (histéresis) y que `n=0` o un valor nulo no se lea como cero medido.

## 6. Pruebas
Hoy solo `ModuleBoundariesTest` (Spring Modulith `verify()`, CP-03), que comprueba las fronteras de este módulo junto con las de los demás. Las pruebas de dominio llegan con la implementación.

## 7. Decisiones
D-02 (monolito modular), RNF-22 (fronteras verificadas); 03 §6. Dibujo de las dependencias: `docs/architecture/c4-components.md`.

> Contrato 1.4.0 (a0e443c): se añadió la serie de latidos y el nombre del nodo a las respuestas; este módulo cambió en consecuencia (ver a0e443c). Sin cambio de reglas ni de invariantes.
