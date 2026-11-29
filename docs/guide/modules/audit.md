# Módulo `audit`

**Estado.** Implementado: puerta `AuditTrail` (LOTE-F1-04), escucha de `AuditRequested` (LOTE-F2-04) y, en F3 (LOTE-F3-06, SPEC-018), consulta de auditoría y de registros de la aplicación.

## 1. Responsabilidad
Registro de auditoría solo inserción y su consulta; los demás módulos escriben aquí. Fuente: 06 §3, D-18. Qué no hace: no lee tablas de otro módulo ni usa clases de `internal` ajenas.

## 2. API
`AuditTrail.system(action, entityType, entityId, spaceId, detail)` y `AuditTrail.user(...)` insertan una fila `actor_kind = system` en `audit_log` dentro de la transacción del llamador (`audit/internal/JdbcAuditTrail`). Primer uso: `node.cut` de `devices` (INV-15). Dependencias permitidas, declaradas con `@ApplicationModule(allowedDependencies = …)`: `shared`, `shared :: web` y `shared :: logging`. La prueba de módulos (CP-03) falla ante una dependencia fuera de esa lista, un ciclo o un acceso a `internal` ajeno.

## 3. Tablas
`audit_log` (solo inserción: la base rechaza `UPDATE`, `DELETE` y `TRUNCATE` con 42501; retención de 1 año) y `app_log` (partición diaria, retención de 30 días, escrita por `shared/logging`). Migraciones `V1_15__audit_init.sql` y `shared/V202611271410` (`maintain_log_partitions()`). Modelo completo en `docs/specs/SPEC-001-modelo-datos.md`.

## 4. Eventos
Consume `AuditRequested` (de `shared`). No publica eventos.

## 5. Invariantes que protegerá
Registro de solo inserción (DLT-019) y alcance por espacio en la consulta de registros (INV-05): el `operator` ve solo los de sus espacios asignados, tomados de `space_assignment` en cada petición; los registros sin `space_id` son del `admin`.

## 6. Pruebas
`AuditAndAppLogApiTest` (filtros, rechazo de `UPDATE`/`DELETE`, búsqueda por `correlation_id` con alcance), `RetentionAndPartitionsTest` (retención y particiones, en `operations`) y `ModuleBoundariesTest` (CP-03). La verificación del CP-27 en la nube sigue [NO VERIFICADO] hasta su fila EV-###.

## 7. Decisiones
D-02 (monolito modular), RNF-22 (fronteras verificadas); D-18. Dibujo de las dependencias: `docs/architecture/c4-components.md`.

> Lote 06 (ac08fdb): `AuditTrail` suma `user(...)`, que registra acciones de una persona (`actor_kind = user`, con su `actor_id`), por ejemplo la cuarentena manual de un nodo (DLT-028). `system(...)` conserva su comportamiento.

## F2 · Registro por evento
`AuditRequestListener` escribe cada `AuditRequested` publicado desde `shared`, de forma síncrona y dentro de la transacción del publicador (DLT-019): si la operación se revierte, la auditoría también. Lo usan, entre otros, `space` (`SpaceAudit`) e `identity`. Si el evento no trae actor (`actorId` nulo, por ejemplo una acción de un proceso programado de `operations`), se registra como acción del sistema (`trail.system`) y no como acción de usuario (LOTE-F4-07).

Pregunta de defensa: **¿qué garantiza que no se pierda una auditoría?** Se escribe en la misma transacción que el cambio y la tabla solo admite inserciones.

## F3 · Consulta de auditoría y de registros (LOTE-F3-06)
`GET /api/v1/audit-logs` (solo `admin`; actor, acción, espacio y fecha) y `GET /api/v1/app-logs` (`operator` en sus espacios y `admin`; `correlation_id`, `traceparent`, `msg_id`, nivel y fecha) viven en `audit/internal/LogController`. `JdbcAuditTrail` ahora guarda el `correlation_id` de la petición. El escritor asíncrono de `app_log` está en `shared/logging` (cola acotada, lotes, contingencia a la salida estándar). Dependencias: `shared`, `shared :: web`, `shared :: logging`. Migración `V202611271410` (columna `space_id` en `app_log` e índices). Pruebas: `AuditAndAppLogApiTest`. Especificación: `docs/specs/SPEC-018-auditoria-registros-arco.md`.

Pregunta de defensa: **¿cómo se sigue un mensaje del nodo a la interfaz?** Por el `traceparent` del sobre MQTT: su trace-id es el `correlation_id` de todos los registros del recorrido.

## Preguntas de defensa
1. **¿Cómo se demuestra que la auditoría no se puede alterar?** La base rechaza `UPDATE`, `DELETE` y `TRUNCATE` sobre `audit_log` para la identidad de la aplicación y la API no expone rutas de edición (`AuditAndAppLogApiTest`).
2. **¿Por qué el registro de la aplicación no bloquea las peticiones?** El escritor usa una cola acotada de 10 000, escribe por lotes en otro hilo y, si la base falla, cae a la salida estándar; si la cola se llena, descarta y cuenta (D-18).
3. **¿Quién puede ver qué registros?** `audit-logs`, solo `admin`; `app-logs`, `admin` y `operator` acotado a sus espacios (403 si pide un espacio ajeno).
4. **¿Dónde están los derechos de acceso y supresión (ARCO)?** En `identity/internal/privacy`, no en `audit`; aquí solo queda la fila `identity.data.exported` o `identity.account.anonymized`.

## F4 · Actor del sistema en eventos sin persona (LOTE-F4-07)
[`AuditRequestListener`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/audit/internal/AuditRequestListener.java) elige el tipo de actor según el evento: con `actorId` llama a `trail.user(...)` (`actor_kind = user`); sin él, a `trail.system(...)` (`actor_kind = system`, sin `actor_id`). Antes toda solicitud se registraba como acción de usuario, lo que dejaba filas de persona sin persona cuando el origen era un proceso automático (por ejemplo, `webhook.disabled`, que publica el despachador de `integration` al desactivar un *webhook* por fallas). No cambian la tabla, la API ni las dependencias. Sin prueba unitaria propia del oyente [NO VERIFICADO por prueba].

Pregunta de defensa: **¿cómo distingue la auditoría una acción de persona de una automática?** Por `actor_kind`: el oyente usa `system` cuando el evento no trae actor, así el filtro por actor de `GET /api/v1/audit-logs` no atribuye a nadie lo que hizo un proceso.
