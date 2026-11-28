# Módulo `operations`

**Estado.** Desde LOTE-F3-06 aloja los manejadores del planificador de plataforma: `PARTITION_MAINTENANCE` y `PURGE` (SD-09, DLT-025). El tablero de tareas (`work_item`) tiene tabla pero aún no tiene rutas ni código. El respaldo y el ensayo de restauración (LOTE-F3-07) viven en `shared/metrics/backup`, no aquí.

## 1. Responsabilidad
Tablero de tareas de operadores e incidencias. Fuente: 06 §3, D-24. Qué no hace: no lee tablas de otro módulo ni usa clases de `internal` ajenas.

## 2. API
API pública vacía (el paquete raíz solo contiene `package-info.java`); `operations/internal/` contiene los dos manejadores del planificador. Dependencias permitidas, declaradas con `@ApplicationModule(allowedDependencies = …)`: `shared`, `space`, `audit`, `identity`, `alerting`, `devices`, `scheduling`. La prueba de módulos (CP-03) falla ante una dependencia fuera de esa lista, un ciclo o un acceso a `internal` ajeno.

## 3. Tablas
`work_item` (tablero de tres columnas con prioridad, `V1_12`) y `backup_drill` (ensayos de restauración, `V202611261350`; su código reside en `shared/metrics/backup` porque `operations` no admite `shared :: web`). Los manejadores no poseen tablas: borran en las de otros módulos y llaman a `maintain_log_partitions()`.

## 4. Eventos
Ninguno publicado ni consumido.

## 5. Invariantes que protegerá
Hoy: la purga y el mantenimiento son idempotentes por ventana y acotados (lotes de 1000, máximo 500 por ejecución). El tablero protegerá que cada tarea tenga responsable y alcance de espacio verificados cuando se implemente.

## 6. Pruebas
`RetentionAndPartitionsTest` (2 500 filas vencidas y 3 vigentes: quedan 3) y `ModuleBoundariesTest` (CP-03).

## 7. Decisiones
D-02 (monolito modular), RNF-22 (fronteras verificadas); D-24. Dibujo de las dependencias: `docs/architecture/c4-components.md`.

## F3 · Mantenimiento y retención (LOTE-F3-06)
`PartitionMaintenanceHandler` llama a `maintain_log_partitions()` (función con privilegios del dueño): crea las particiones diarias de `app_log`, aplica la retención de 30 días y de 1 año en `audit_log`. `RetentionPurgeHandler` borra por lotes de 1000 (máx. 500 lotes por ejecución) `ai_call` a 90 días, `ai_conversation` vencida, sesiones vencidas y reservas de más de 12 meses (03 §8, DAT-03). Ambos son idempotentes por ventana. Prueba: `RetentionAndPartitionsTest`. Especificación: `SPEC-018`.

## Costo de nube (FE-93)
`CloudCostSource` tiene dos fuentes: ninguna (por omisión) y `CloudWatchCostSource` con `spazia.costs.cloud.source=cloudwatch` (`SPAZIA_COSTS_CLOUD_SOURCE`), que lee `AWS/Billing EstimatedCharges` por `ServiceName` en us-east-1 con `GetMetricData` y degrada a vacío ante cualquier error. Prueba: `CloudWatchCostSourceTest` (cliente doble).

## Preguntas de defensa
1. **¿Por qué la purga borra por lotes y con tope?** Un `DELETE` único sobre millones de filas bloquea y llena el registro de transacciones; 1000 filas por lote y 500 lotes por ejecución acotan la carga y el resto se completa en la ventana siguiente.
2. **¿Por qué el mantenimiento de particiones es una función de la base?** Necesita privilegios del dueño (crear particiones y quitar `UPDATE`/`DELETE` a las nuevas); la aplicación solo recibe `EXECUTE` (`SECURITY DEFINER`).
3. **¿Qué datos se purgan y con qué plazo?** `ai_call` a 90 días, conversaciones vencidas, sesiones vencidas y reservas de más de 12 meses (03 §8).
