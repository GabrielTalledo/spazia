# Módulo `occupancy`

**Estado.** Manejador de `occupancy` implementado (LOTE-F1-04, SPEC-006 R12); nivel con histéresis y estado vigente llegan en LOTE-F1-05.

## 1. Responsabilidad
Conteos, agregados y nivel de ocupación con histéresis. Fuente: 03 §6. Qué no hace: no lee tablas de otro módulo ni usa clases de `internal` ajenas.

## 2. API
Sin API pública propia: `occupancy/internal/OccupancyHandler` implementa `NodeMessageHandler` de `devices` para `kind = occupancy`. Cada conteo de una zona del espacio se inserta con AP-06 y la regla de 120 s (INV-02); una zona ajena se descarta con `schema_invalid` [SUPUESTO]; el modelo se resuelve con `ModelCatalog` (desconocido → nulo [SUPUESTO]). Si la fila se creó o reemplazó, se recalculan hora y día. Dependencias permitidas, declaradas con `@ApplicationModule(allowedDependencies = …)`: `shared`, `space`, `devices`. La prueba de módulos (CP-03) falla ante una dependencia fuera de esa lista, un ciclo o un acceso a `internal` ajeno.

## 3. Tablas
`occupancy_count`, `occupancy_hour`, `occupancy_day` (data-model §3.4); SQL en `OccupancyStore`. Un conteo omitido (`skipped`/`error`) se guarda nulo, nunca 0, y no cuenta en `n_valid` (INV-03). `n_expected` = 60 por hora (3600 s / `vision.every_s` de 60 s, `spazia.ingest.vision-every-s`) [SUPUESTO hasta LOTE-F1-06]; el día suma las horas con conteos y guarda `peak_hour` local. Pruebas: `OccupancyIngestTest` (INV-02, INV-03, INV-18 con semilla fija).

## 4. Eventos
Ninguno publicado ni consumido todavía. Las relaciones previstas están en `docs/architecture/c4-components.md`.

## 5. Invariantes que protegerá
Protegerá que el nivel no oscile ante ruido (histéresis) y que `n=0` o un valor nulo no se lea como cero medido.

## 6. Pruebas
Hoy solo `ModuleBoundariesTest` (Spring Modulith `verify()`, CP-03), que comprueba las fronteras de este módulo junto con las de los demás. Las pruebas de dominio llegan con la implementación.

## 7. Decisiones
D-02 (monolito modular), RNF-22 (fronteras verificadas); 03 §6. Dibujo de las dependencias: `docs/architecture/c4-components.md`.
