# Módulo `audit`

**Estado.** Puerta `AuditTrail` (LOTE-F1-04) y, desde LOTE-F2-04, escucha de `AuditRequested` para registrar acciones de personas.

## 1. Responsabilidad
Registro de auditoría solo inserción y su consulta; los demás módulos escriben aquí. Fuente: 06 §3, D-18. Qué no hace: no lee tablas de otro módulo ni usa clases de `internal` ajenas.

## 2. API
`AuditTrail.system(action, entityType, entityId, spaceId, detail)` inserta una fila `actor_kind = system` en `audit_log` dentro de la transacción del llamador (`audit/internal/JdbcAuditTrail`). Primer uso: `node.cut` de `devices` (INV-15). Dependencias permitidas, declaradas con `@ApplicationModule(allowedDependencies = …)`: `shared`. La prueba de módulos (CP-03) falla ante una dependencia fuera de esa lista, un ciclo o un acceso a `internal` ajeno.

## 3. Tablas
Sin tablas todavía. El modelo de datos está en `docs/specs/SPEC-001-modelo-datos.md`; las migraciones entran con el módulo en F1.

## 4. Eventos
Ninguno publicado ni consumido todavía. Las relaciones previstas están en `docs/architecture/c4-components.md`.

## 5. Invariantes que protegerá
Protegerá que el registro sea de solo inserción y que toda acción sensible deje fila.

## 6. Pruebas
Hoy solo `ModuleBoundariesTest` (Spring Modulith `verify()`, CP-03), que comprueba las fronteras de este módulo junto con las de los demás. Las pruebas de dominio llegan con la implementación.

## 7. Decisiones
D-02 (monolito modular), RNF-22 (fronteras verificadas); D-18. Dibujo de las dependencias: `docs/architecture/c4-components.md`.

> Lote 06 (ac08fdb): `AuditTrail` suma `user(...)`, que registra acciones de una persona (`actor_kind = user`, con su `actor_id`), por ejemplo la cuarentena manual de un nodo (DLT-028). `system(...)` conserva su comportamiento.

## F2 · Registro por evento
`AuditRequestListener` escribe cada `AuditRequested` publicado desde `shared`, de forma síncrona y dentro de la transacción del publicador (DLT-019): si la operación se revierte, la auditoría también. Lo usan, entre otros, `space` (`SpaceAudit`) e `identity`.

Pregunta de defensa: **¿qué garantiza que no se pierda una auditoría?** Se escribe en la misma transacción que el cambio y la tabla solo admite inserciones.
