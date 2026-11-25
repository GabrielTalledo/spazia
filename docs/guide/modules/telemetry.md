# Módulo `telemetry`

**Estado.** Manejador de `readings` implementado (LOTE-F1-04, SPEC-006 R12 a R16); estado vigente, series y SSE llegan en LOTE-F1-05.

## 1. Responsabilidad
Ingesta desde la cola, lecturas por minuto, agregados y estado vigente por espacio; depende solo de la cola. Fuente: 06 §3, D-05. Qué no hace: no lee tablas de otro módulo ni usa clases de `internal` ajenas.

## 2. API
Sin API pública propia: `telemetry/internal/ReadingsHandler` implementa el puerto `NodeMessageHandler` de `devices` para `kind = readings`. Por cada minuto y variable comprueba que la variable esté habilitada en el espacio (`variable_not_enabled`, R17) y dentro de su rango (`value_out_of_range`), inserta con AP-06 (clave natural; la fila marcada `ts_skewed` solo la reemplaza una sin marcar, X-01) y, si la fila se creó o reemplazó, recalcula su hora (UTC) y su día civil del espacio (OC-02). Devuelve creadas, reemplazadas, duplicadas y el indicador `live` (R15: no si `backfill` o si el `ts` tiene más de 2 periodos). Dependencias permitidas, declaradas con `@ApplicationModule(allowedDependencies = …)`: `shared`, `space`, `devices`. La prueba de módulos (CP-03) falla ante una dependencia fuera de esa lista, un ciclo o un acceso a `internal` ajeno.

## 3. Tablas
`reading_minute`, `reading_hour`, `reading_day` (data-model §3.3); SQL en `ReadingStore`. Un minuto sin dato se guarda con `n = 0` y nulos, nunca 0 (INV-03, CP-04); cada agregado lleva su `n` (RNF-05).

## 4. Eventos
Ninguno publicado ni consumido todavía. Las relaciones previstas están en `docs/architecture/c4-components.md`.

## 5. Invariantes que protege
Protege la idempotencia de la ingesta (un reenvío no duplica lecturas) y que la ingesta dependa solo de la cola (INV-01).

## 6. Pruebas
`ReadingsIngestTest`: RNF-06/R12 (1000 mensajes × 3 → 1000 filas por variable), X-01/R13 (119 s / 121 s y sustitución en un solo sentido), CP-04/R16, R15 e INV-18 (propiedad con semilla fija: los agregados igualan su recálculo); más `ModuleBoundariesTest` (CP-03).

## 7. Decisiones
D-02 (monolito modular), RNF-22 (fronteras verificadas); D-05. Dibujo de las dependencias: `docs/architecture/c4-components.md`.
