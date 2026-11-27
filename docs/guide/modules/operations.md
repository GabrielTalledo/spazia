# Módulo `operations`

**Estado.** Desde LOTE-F3-06 aloja los manejadores del planificador de plataforma: `PARTITION_MAINTENANCE` y `PURGE` (SD-09, DLT-025). El tablero de tareas sigue pendiente.

## 1. Responsabilidad
Tablero de tareas de operadores e incidencias. Fuente: 06 §3, D-24. Qué no hace: no lee tablas de otro módulo ni usa clases de `internal` ajenas.

## 2. API
API pública vacía por ahora (el paquete raíz `pe.edu.pucp.tesis.spazia.operations` solo contiene `package-info.java`; la implementación irá en `operations/internal/`). Dependencias permitidas, declaradas con `@ApplicationModule(allowedDependencies = …)`: `shared`, `space`, `audit`, `identity`, `alerting`, `devices`. La prueba de módulos (CP-03) falla ante una dependencia fuera de esa lista, un ciclo o un acceso a `internal` ajeno.

## 3. Tablas
Sin tablas todavía. El modelo de datos está en `docs/specs/SPEC-001-modelo-datos.md`; las migraciones entran con el módulo en F1.

## 4. Eventos
Ninguno publicado ni consumido todavía. Las relaciones previstas están en `docs/architecture/c4-components.md`.

## 5. Invariantes que protegerá
Protegerá que cada tarea tenga responsable y alcance de espacio verificados.

## 6. Pruebas
Hoy solo `ModuleBoundariesTest` (Spring Modulith `verify()`, CP-03), que comprueba las fronteras de este módulo junto con las de los demás. Las pruebas de dominio llegan con la implementación.

## 7. Decisiones
D-02 (monolito modular), RNF-22 (fronteras verificadas); D-24. Dibujo de las dependencias: `docs/architecture/c4-components.md`.

## F3 · Mantenimiento y retención (LOTE-F3-06)
`PartitionMaintenanceHandler` llama a `maintain_log_partitions()` (función con privilegios del dueño): crea las particiones diarias de `app_log`, aplica la retención de 30 días y de 1 año en `audit_log`. `RetentionPurgeHandler` borra por lotes de 1000 (máx. 500 lotes por ejecución) `ai_call` a 90 días, `ai_conversation` vencida, sesiones vencidas y reservas de más de 12 meses (03 §8, DAT-03). Ambos son idempotentes por ventana. Prueba: `RetentionAndPartitionsTest`. Especificación: `SPEC-018`.
