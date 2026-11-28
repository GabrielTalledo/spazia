# Módulo `telemetry`

**Estado.** Manejador de `readings` (LOTE-F1-04, SPEC-006 R12 a R16), condiciones actuales y series (LOTE-F1-05); índice de condición (F2); serie publicada para la API pública (LOTE-F4-05). El flujo en vivo lo documenta `shared`.

## 1. Responsabilidad
Ingesta desde la cola, lecturas por minuto, agregados y estado vigente por espacio; depende solo de la cola. Fuente: 06 §3, D-05. Qué no hace: no lee tablas de otro módulo ni usa clases de `internal` ajenas.

## 2. API
API publicada: los puertos `ReadingsView` y `PublicReadingSeries`. El manejador `telemetry/internal/ReadingsHandler` implementa el puerto `NodeMessageHandler` de `devices` para `kind = readings`. Por cada minuto y variable comprueba que la variable esté habilitada en el espacio (`variable_not_enabled`, R17) y dentro de su rango (`value_out_of_range`), inserta con AP-06 (clave natural; la fila marcada `ts_skewed` solo la reemplaza una sin marcar, X-01) y, si la fila se creó o reemplazó, recalcula su hora (UTC) y su día civil del espacio (OC-02). Devuelve creadas, reemplazadas, duplicadas y el indicador `live` (R15: no si `backfill` o si el `ts` tiene más de 2 periodos). Dependencias permitidas, declaradas con `@ApplicationModule(allowedDependencies = …)`: `shared`, `shared :: web`, `space`, `devices`. La prueba de módulos (CP-03) falla ante una dependencia fuera de esa lista, un ciclo o un acceso a `internal` ajeno.

### Lectura (RF-07, RF-08, R19 a R22)
- `GET /api/v1/spaces/{id}/current` (`TelemetryController`, `TelemetryQuery`): la edad se calcula en el servidor, `age_s = now − ts` (con `ts_skewed`, `now − ingested_at` de la fila del minuto, X-19). Periodo de publicación: 60 s dentro de `space.opening_hours` y 300 s (`idle_every_s`) fuera. Con `age_s` mayor que 2 periodos la variable sale con `value` y `category` nulos, `stale = true` y `age_s` (INV-03); 2 periodos exactos aún muestran valor. `opening_hours` es un objeto `mon`..`sun` con intervalos `["HH:MM","HH:MM"]` en hora local del espacio; `{}` es siempre cerrado. La ocupación sale de `shared.OccupancyView` (suma de las últimas capturas por zona y nivel más alto), con el mismo criterio de «sin dato».
- `GET /api/v1/spaces/{id}/series?variable=`: minuto si el rango cabe en 500 minutos, hora si cabe en 500 horas, día civil de la zona del espacio (America/Lima por omisión) si no; sobre 500 puntos, LTTB (`shared.Lttb`) sobre las medias con dato más los extremos del rango. Los huecos son puntos con `mean`/`min`/`max` nulos y `n = 0`; cada punto lleva su `n`. Sin `from`/`to`, las últimas 24 horas con fin al minuto. `variable` es obligatoria (400 si falta o no está habilitada) aunque el contrato la marca opcional [SUPUESTO; propuesta de cambio aditivo]. `next_cursor` es siempre nulo.
- Caché y validadores: las series se guardan serializadas en `shared.SeriesCache` (Caffeine, 60 s, por espacio y consulta) y `ReadingsHandler` las invalida al confirmar la ingesta; `ETag` = SHA-256 del cuerpo. `/current` usa un `ETag` de `version` + variables obsoletas + ventana de 30 s, de modo que un 304 no congela la edad más de 30 s. 404 si el espacio no es visible, 403 si está fuera de alcance (`SpaceAccessPolicy`, DLT-037).
- Cierre de huecos (LOTE-F1-05): `LiveStateReader` implementa `shared.LiveStateSource` y entrega el `CurrentConditions` completo en el evento SSE `state` (misma consulta de `/current`, leída tras la ventana de 1 s). `/series` exige `variable` (400 si falta). `/stream?space_id=` responde 404 o 403 al abrir (DLT-037); sin parámetro envía los espacios permitidos. `node_online` de `/current` se omite: `node.link_state` no existe y el último latido vive en `devices`, sin API pública para `telemetry` [NO VERIFICADO]; se completa en el lote 06.

## 3. Tablas
`reading_minute`, `reading_hour`, `reading_day` (data-model §3.3); SQL en `ReadingStore`. Un minuto sin dato se guarda con `n = 0` y nulos, nunca 0 (INV-03, CP-04); cada agregado lleva su `n` (RNF-05).

## 4. Eventos
Estado vigente (LOTE-F1-05): en la transacción de la ingesta, `space_state` se actualiza con `WHERE excluded.ts > space_state.ts` (con el mismo `ts` solo gana una fila `replaced`; un duplicado nunca), con la banda del catálogo (nula sin valor). Si el mensaje sale en vivo (no `backfill`, R15) hace `pg_notify('spazia_live', {space_id, kind, version})`; PostgreSQL lo entrega al confirmar. Sin eventos de Modulith. Las relaciones previstas están en `docs/architecture/c4-components.md`.

## 5. Invariantes que protege
Protege la idempotencia de la ingesta (un reenvío no duplica lecturas) y que la ingesta dependa solo de la cola (INV-01).

## 6. Pruebas
`TelemetryQueryTest` (R19 con reloj fijo: 2 y 3 periodos abierto y cerrado, fila marcada; R20: 1 h, 1 d, 1 mes, 1 año y 800 días ≤ 500 puntos con extremos y huecos nulos), `TelemetryReadApiTest` (R22: 304; 403/404; suma de zonas de ocupación), `ReadingsIngestTest`: RNF-06/R12 (1000 mensajes × 3 → 1000 filas por variable), X-01/R13 (119 s / 121 s y sustitución en un solo sentido), CP-04/R16, R15 e INV-18 (propiedad con semilla fija: los agregados igualan su recálculo); `SpaceStateTest` (X-04 orden inverso y duplicado, INV-03 banda nula, R15 aviso solo en vivo); más `ModuleBoundariesTest` (CP-03).

## 7. Decisiones
D-02 (monolito modular), RNF-22 (fronteras verificadas); D-05. Dibujo de las dependencias: `docs/architecture/c4-components.md`.

> Contrato 1.4.0 (a0e443c): se añadió la serie de latidos y el nombre del nodo a las respuestas; este módulo cambió en consecuencia (ver a0e443c). Sin cambio de reglas ni de invariantes.

## F2 · Índice de condición y vista de lectura
`ComfortIndex` (FE-40, RF-11) calcula el índice explicable: máximo entre la severidad del IUV (escala OMS) y la del calor (índice de calor NWS, regresión de Rothfusz, CP-08), subido un escalón con ocupación alta, e informa qué componente decide; es una función pura y sin dato no cuenta (INV-03). `ReadingsView` y `JdbcReadingsView` son el puerto de lectura que usan otros módulos en lugar de consultar las tablas; `TelemetryController` expone el índice con la condición actual.

Pregunta de defensa: **¿por qué un puerto de lectura y no consultar `reading_minute`?** Las fronteras de Modulith impiden leer tablas de otro módulo.

## F4 · API pública (LOTE-F4-05, SPEC-022)
`PublicReadingSeries` entrega a `integration` medias, mínimos, máximos y `n` por hora o por día, solo de horas y días ya consolidados; nunca filas por minuto. Sin dato, los valores son nulos (INV-03).

```mermaid
flowchart LR
  Q[Cola] --> H[ReadingsHandler] --> M[(reading_minute)] --> A[(reading_hour / reading_day)]
  H --> S[(space_state)] --> V[Panel en vivo]
  A --> P[PublicReadingSeries] --> I[integration]
```

## Preguntas de defensa
1. **¿Por qué un reenvío no duplica lecturas?** La clave natural y la inserción idempotente hacen que la segunda llegada cuente como duplicada (INV-02). Ver [`ReadingStore`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/telemetry/internal/ReadingStore.java) y [`ReadingsIngestTest`](../../../backend/src/test/java/pe/edu/pucp/tesis/spazia/telemetry/ReadingsIngestTest.java).
2. **¿Por qué un dato viejo se muestra sin valor?** Con una edad mayor que dos periodos, presentarlo como vigente sería engañoso; sale nulo y marcado como obsoleto (INV-03). Ver [`TelemetryQuery`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/telemetry/internal/TelemetryQuery.java).
3. **¿Por qué un puerto de lectura y no consultar `reading_minute`?** Las fronteras de Modulith impiden depender de las tablas de otro módulo. Ver [`PublicReadingSeries`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/telemetry/PublicReadingSeries.java).
4. **¿Por qué las series largas se reducen con LTTB?** Se limitan a 500 puntos conservando la forma y los extremos, sin inventar valores en los huecos. Ver [`Lttb`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/shared/Lttb.java).
