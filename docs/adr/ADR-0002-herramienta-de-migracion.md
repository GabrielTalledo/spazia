---
status: "accepted"
date: 2026-11-25
decision-makers: arquitecto del proyecto; aprueba el tesista
consulted: responsable de calidad (revisión de LOTE-F0-02)
informed: responsables del núcleo y de infraestructura
---

# ADR-0002 · Herramienta y reglas de migración del esquema

Registra cómo se crea y evoluciona el esquema de PostgreSQL 18 (D-04, D-11): herramienta, ubicación, nomenclatura, orden por módulo y reglas de evolución. Toca SD-07 («una migración inicial limpia por módulo, luego aditivas»), D-02 (módulos de Spring Modulith), D-18 (particiones) e INV-02 e INV-18 a través de las restricciones que las migraciones crean. No cambia el QUÉ del producto: no requiere delta. Sin evidencia medida todavía; las cifras son ESTIMADAS.

## 1. Contexto

- La política de evolución exige fijar la herramienta en F0, migraciones solo hacia adelante, cambios incompatibles en dos lotes (expandir y contraer), que la CI aplique todas las migraciones sobre datos semilla y un volcado antes de migrar `prod`.
- SD-07 pide una migración inicial limpia por módulo; el núcleo tiene 16 módulos y el esquema de [SPEC-001](../specs/SPEC-001-modelo-datos.md) tiene 47 tablas, 7 particionadas con `pg_partman` y restricciones EXCLUDE con `btree_gist`.
- El SQL nativo es imprescindible: EXCLUDE, índices parciales y BRIN, `tstzrange`, `partman.create_parent` y el guardián de `audit_log` no tienen equivalente portable.
- La migración inicial se aplica en F1; si no se decide ahora, LOTE-F0-06 no puede dejar el esqueleto del núcleo listo para F1.

## 2. Opciones

Criterios y peso: SQL nativo sin traducción (30 %), integración con Spring Boot y con la CI (25 %), simplicidad y explicabilidad para la defensa (20 %), soporte de orden por módulo (15 %), costo y licencia (10 %).

| Opción | Descripción | Ventajas | Desventajas |
|---|---|---|---|
| A | Flyway Community: archivos SQL versionados, una tabla de historial, ejecución al arrancar y en la CI | SQL puro (EXCLUDE, particiones, `partman`); integración automática con Spring Boot; varias ubicaciones permiten una carpeta por módulo; licencia Apache 2.0 | Sin reversión automática (coherente con «solo hacia adelante»); el orden entre módulos depende de la numeración |
| B | Liquibase: registro de cambios en XML/YAML/SQL con *changesets* | Reversión declarativa; precondiciones; también se integra con Spring Boot | El valor está en el formato abstracto, que aquí no sirve (todo es SQL propio de PostgreSQL); más conceptos que explicar; la reversión contradice la política |
| C | Sin herramienta: scripts SQL aplicados por un *script* propio o por Hibernate `ddl-auto` | Nada que aprender | Sin historial ni sumas de verificación; `ddl-auto` no crea EXCLUDE, particiones ni índices parciales y es inaceptable en `prod`; rompe la trazabilidad exigida por la política |

Matriz de puntajes (0 a 5 por criterio; juicio del arquitecto, ESTIMADO; total = Σ peso × puntaje, CALCULADO):

| Criterio | Peso | A Flyway | B Liquibase | C sin herramienta |
|---|---|---|---|---|
| SQL nativo sin traducción | 0,30 | 5 (archivos `.sql` tal cual) | 3 (admite SQL, pero su valor está en el formato abstracto y las precondiciones) | 4 (SQL, pero `ddl-auto` no genera EXCLUDE, particiones ni índices parciales) |
| Integración con Spring Boot y la CI | 0,25 | 5 (autoconfiguración; validación al arrancar) | 5 (autoconfiguración) | 1 (hay que escribir el ejecutor, el historial y las sumas de verificación) |
| Simplicidad y explicabilidad | 0,20 | 4 (un archivo por cambio, una tabla de historial) | 2 (registro de cambios, *changesets*, contextos y reversiones) | 2 (simple de inicio, opaco sin historial) |
| Orden por módulo | 0,15 | 4 (varias ubicaciones; orden por número) | 4 (registros incluidos en orden) | 2 (orden manual) |
| Costo y licencia | 0,10 | 5 (edición comunitaria sin costo) | 3 (cambios de licencia recientes [NO VERIFICADO]) | 5 |
| **Total** | 1,00 | **4,65** | **3,45** | **2,65** |

Cálculo de A: 0,30 × 5 + 0,25 × 5 + 0,20 × 4 + 0,15 × 4 + 0,10 × 5 = 1,50 + 1,25 + 0,80 + 0,60 + 0,50 = 4,65. B: 0,90 + 1,25 + 0,40 + 0,60 + 0,30 = 3,45. C: 1,20 + 0,25 + 0,40 + 0,30 + 0,50 = 2,65. La licencia de cada herramienta se verifica en su fuente oficial al fijar la versión en `versions.md`.

## 3. Decisión

Se elige **A, Flyway Community**, por el SQL nativo sin traducción y la integración directa con Spring Boot y la CI.

Decisión: aceptada el 2026-11-25 al especificar LOTE-F1-01 (SPEC-006 R8), antes de escribir la migración inicial de LOTE-F1-02, como exige AUD-F0-05. Motivo: es la opción mejor puntuada (4,65 frente a 3,45 y 2,65, CALCULADO en la sección 2) y respeta SD-07 y D-02 (paso 1 del método); la versión exacta se fija en `versions.md` contra la documentación oficial de Flyway (paso 2) en LOTE-F1-02.

- Ubicación: `backend/src/main/resources/db/migration/<module>/`, una carpeta por módulo, todas en `spring.flyway.locations`.
- Migraciones iniciales: `V1_<nn>__<module>_init.sql`, con `nn` en el orden topológico de [data-model §8](../architecture/data-model.md) (01 `shared` … 15 `audit`); una sola por módulo (SD-07).
- Migraciones posteriores: `V<AAAAMMDDHHMM>__<module>_<descripción>.sql`, siempre aditivas; un cambio incompatible sigue expandir → migrar datos → contraer en dos lotes.
- Las tablas particionadas se crean en su migración con `partman.create_parent`; la retención se escribe en `partman.part_config`; el trabajo de mantenimiento de `pg_cron` se registra en la migración de `shared`.
- Una migración aplicada nunca se edita: `validateOnMigrate` activo y `cleanDisabled` activo en todo entorno.
- Las migraciones corren con la credencial del rol dueño `spazia_owner` (`spring.flyway.user`, distinta de la del *datasource*); la aplicación usa `spazia_app`, sin DDL (data-model §1). Un control de la CI rechaza migraciones que muten `audit_log` (`UPDATE`, `DELETE`, `TRUNCATE`, `DETACH`, `DROP`).
- Las semillas solo cargan catálogos técnicos (`variable_catalog`) y el administrador semilla; los datos de prueba viven fuera de las migraciones.

## 4. Consecuencias

- **Buenas.** El esquema es explicable archivo por archivo; cada módulo tiene su historia; la CI detecta una migración editada por la suma de verificación.
- **Malas.** Sin reversión automática: un error se corrige con otra migración hacia adelante o con el volcado previo. El orden entre módulos depende de la disciplina de numeración.
- **Obligaciones.** Actualizar `docs/architecture/data-model.md` y `docs/guide/database.md` con cada migración que cambie el esquema; anotar la versión de Flyway en `docs/architecture/versions.md` en LOTE-F0-01 o F1 tras verificarla en su fuente oficial; procedimiento de volcado previo en `docs/runbooks/` (F1).

## 5. Mejor argumento en contra

«Liquibase permite deshacer una migración fallida en `prod` sin restaurar un volcado.» Respuesta: la política fija migraciones solo hacia adelante y volcado previo; una reversión automática de un DDL con datos (borrar una columna nueva ya escrita) pierde datos igual, y la regla de expandir y contraer hace que cada paso sea compatible con el código anterior, de modo que el arreglo es otra migración. El argumento es razonable solo para equipos con muchas migraciones riesgosas por semana, que no es el caso.

## 6. Condición de cambio

Se reabre si: (a) la licencia o las funciones de Flyway Community dejan de cubrir PostgreSQL 18; (b) se requiere más de una base o esquema (cambio de D-11); (c) un cambio de esquema en `prod` necesita reversión y el volcado no basta (incidente con su EV). La reabre el arquitecto con un ADR nuevo.

## 7. Verificación

- F1: la CI aplica todas las migraciones sobre una base vacía con datos semilla y ejecuta las pruebas de esquema de SPEC-001 (R2 a R16); resultado esperado: migración sin error y pruebas en verde. Fila de evidencia prevista en F1.
- F1: una prueba comprueba que existe exactamente una migración `V1_*` por módulo con tablas y que su número respeta el orden de data-model §8.
- PV-05 (DLT-013): restaurar el último volcado en una instancia nueva y comparar conteos por tabla.
