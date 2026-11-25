# Base de datos: qué guarda Spazia y por qué así

Guía para entender y defender el modelo de datos. El detalle de cada columna está en [docs/architecture/data-model.md](../architecture/data-model.md); los requisitos, en [SPEC-001](../specs/SPEC-001-modelo-datos.md); la herramienta de migración, en [ADR-0002](../adr/ADR-0002-herramienta-de-migracion.md).

## 1. La idea en una página

Spazia guarda en **una sola base PostgreSQL 18 y un solo esquema** (D-04, D-11) tres tipos de datos:

```mermaid
flowchart LR
    N[Nodo de borde] -->|lecturas, conteos, latidos, eventos| H[(Capa caliente<br/>minuto, 90 días)]
    H -->|recálculo desde el minuto| T[(Capa tibia<br/>hora 2 años · día sin vencimiento)]
    H -->|volcado| F[(Capa fría S3<br/>2 años)]
    U[Personas] -->|reservas, alertas, tareas| O[(Tablas operativas<br/>con space_id obligatorio)]
    O --> A[(audit_log<br/>solo inserción, 1 año)]
```

- **Series de tiempo** (telemetría y ocupación): muchas filas, siempre en orden de llegada. Se guardan por minuto, se agregan por hora y día, y se borran por particiones enteras.
- **Datos operativos** (espacios, reservas, alertas, órdenes, tareas): pocas filas, muchas reglas. Aquí mandan las claves foráneas, los CHECK y las exclusiones.
- **Registros** (`app_log`, `audit_log`): para diagnosticar y para responder por cada acción.

Son 47 tablas: las 35 del diagrama del diseño y 12 que el diseño pidió completar (sesiones, segundo factor, clientes de API, fotos, conversaciones, despliegues de modelo, cupos, agregados de ocupación, indicadores y registro de aplicación).

## 2. Las cinco decisiones que sostienen el modelo

### 2.1 Cada fila sabe a qué espacio pertenece
Toda tabla operativa lleva `space_id NOT NULL`, y las hijas apuntan al par `(space_id, id)` del padre. Ejemplo: una alerta del espacio A no puede colgar de una regla del espacio B porque la clave foránea compuesta no lo permite. En el prototipo `space_id` admitía nulo y la regla de no solapamiento se eludía; aquí es imposible (X-03).

### 2.2 Los duplicados se resuelven en la base, no en el código
El nodo reenvía mensajes cuando pierde la red. Cada lectura tiene una **clave natural** `(space_id, variable_id, ts)`: si llega dos veces, la segunda no crea otra fila. Los eventos y acuses llevan `UNIQUE (node_id, msg_id)` (INV-02). Y si un nodo con la hora mal (`ts_skewed`) manda un valor, este nunca pisa al valor correcto, pero sí es reemplazado cuando llega el correcto.

### 2.3 Una sola tabla para el calendario
Reservas, cierres y eventos ocupan una **franja** en `calendar_slot`, y una restricción `EXCLUDE` impide que dos franjas activas del mismo espacio se solapen. En el prototipo reservas y bloqueos estaban en tablas separadas y un cierre podía cruzarse con una reserva. Con 20 solicitudes simultáneas por la misma hora, solo una gana; las demás reciben 409. Medido en la prueba de esquema: bajo esa contención PostgreSQL rechaza a las perdedoras unas veces con violación de exclusión (`23P01`) y otras con interbloqueo (`40P01`); el traductor de errores del núcleo debe devolver 409 en ambos casos.

### 2.4 Lo viejo se borra por particiones
Las tablas de alto volumen se dividen por mes (`app_log` por día). Borrar tres meses de lecturas es eliminar una partición, una operación instantánea, en lugar de millones de `DELETE` que inflan la base (D-18). Como se borra el mes entero, una retención de 90 días conserva de hecho entre 90 y 120 días (CALCULADO).

### 2.5 Los agregados se recalculan, no se suman a ciegas
Las tablas por hora y día se **recalculan desde el minuto** cada vez que un minuto se crea o reemplaza. Así un reenvío no cuenta dos veces y el agregado siempre coincide con su recálculo (INV-18), lo que una prueba verifica.

## 3. Cómo se elige un índice

Cada índice responde a un **patrón de acceso** (AP-01 a AP-30): una consulta concreta con su frecuencia. Si una consulta no está en la lista, no tiene índice; si un índice no tiene consulta, sobra. Tres tipos:

| Tipo | Cuándo | Ejemplo |
|---|---|---|
| B-tree parcial | se consultan solo las filas «vivas» | alertas no cerradas (AP-09), órdenes pendientes (AP-16), tareas vencidas (AP-14) |
| GiST | rangos que no deben solaparse | franjas del calendario (AP-11), asignación de nodos (AP-08) |
| BRIN | tablas enormes ordenadas por tiempo | `ts` de `app_log`, `audit_log`, `ai_call`; `ingested_at` de las lecturas |

## 4. Nulo no es cero

Un valor ausente se guarda como **nulo**, nunca como 0 (INV-03). Un conteo omitido por poca luz tiene `count` nulo y calidad `skipped`; un CHECK rechaza un conteo nulo con calidad `ok`. Fuera de ese caso, toda columna es `NOT NULL` salvo marcas de tiempo que aún no ocurren o datos que no aplican al tipo de fila (lista completa en data-model §6).

## 5. Datos personales

El inventario (data-model §7) dice, por cada dato personal, en qué tabla está, para qué, cuánto dura y quién lo ve. Las imágenes de personas nunca se guardan; el asistente guarda metadatos de costo por 90 días y el contenido de las conversaciones solo 30 días, visible solo para su dueño. La auditoría es de solo inserción: ni la aplicación ni el dueño de la tabla pueden modificarla.

## 6. Cómo evoluciona

Cada módulo tiene su carpeta de migraciones y una migración inicial `V1_<nn>__<module>_init.sql`; luego solo se agregan migraciones. Un cambio incompatible se hace en dos pasos: expandir (agregar lo nuevo y copiar datos) y contraer (quitar lo viejo cuando nadie lo usa). Antes de migrar producción se toma un volcado.

### 6.1 Cómo se crea la base local
1. `bootstrap.sql` (fuera de las migraciones) crea las extensiones y los dos roles: `spazia_owner` (migra y es dueño) y `spazia_app` (la aplicación, sin DDL). La Compose lo ejecuta al crear el volumen y fija las contraseñas desde `compose.env`.
2. Las migraciones se aplican al arrancar el núcleo (Flyway como `spazia_owner`) o, sin levantarlo, con `sh scripts/db-migrate` (variables `SPAZIA_DB_*`; si la base ya tiene el esquema no hace nada).
3. Las particiones no tienen partición por defecto: una fecha fuera de rango se rechaza. Las tablas pequeñas se purgan con procedimientos `purge_<tabla>` que agenda `pg_cron`.
4. Los controles `scripts/ci/check_migrations.py` impiden tocar `audit_log` desde una migración y exigen una sola `V1_<nn>__<módulo>_init.sql` por módulo.
El ensayo de volcado y restauración está en [docs/runbooks/db-migration.md](../runbooks/db-migration.md).

## 7. Preguntas de defensa

1. **¿Por qué una sola base y no una por módulo?** Porque el sistema tiene un solo equipo y una carga moderada; una base reduce costo y operación (D-04, D-11). Las fronteras se mantienen: cada tabla tiene un módulo dueño y las claves foráneas solo apuntan a módulos anteriores.
2. **¿Cómo evita una doble reserva sin bloquear toda la tabla?** Con `EXCLUDE USING gist` sobre `(space_id, slot)`: la base rechaza el solape aunque lleguen 20 solicitudes a la vez, y solo bloquea las filas en conflicto.
3. **¿Qué pasa si el nodo reenvía el mismo mensaje cinco veces?** Nada: la clave natural y `UNIQUE (node_id, msg_id)` lo absorben. El prototipo midió 0 duplicados con 5 reenvíos; Spazia lo vuelve a medir en F1.
4. **¿Por qué `node_event` no está particionada si es de la capa caliente?** Porque una tabla particionada solo admite una clave única que incluya la clave de partición, y el invariante INV-02 exige `UNIQUE (node_id, msg_id)` exacto. Su volumen es bajo, así que se purga por lotes.
5. **¿Cómo sabe que un agregado es correcto?** Porque se recalcula desde el minuto y una prueba (CP-04) compara el valor guardado con su recálculo.
