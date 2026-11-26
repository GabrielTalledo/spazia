# Módulo `identity`

**Estado.** Esqueleto: solo existen el paquete y su declaración de fronteras. Sin lógica ni tablas todavía (SPEC-005; el contenido llega en F1).

## 1. Responsabilidad
Ingreso, sesiones, usuarios, roles y asignación a espacios. Fuente: 06 §3, D-09, D-11. Qué no hace: no lee tablas de otro módulo ni usa clases de `internal` ajenas.

## 2. API
API pública vacía por ahora (el paquete raíz `pe.edu.pucp.tesis.spazia.identity` solo contiene `package-info.java`; la implementación irá en `identity/internal/`). Dependencias permitidas, declaradas con `@ApplicationModule(allowedDependencies = …)`: `shared`, `space`, `audit`. La prueba de módulos (CP-03) falla ante una dependencia fuera de esa lista, un ciclo o un acceso a `internal` ajeno.

## 3. Tablas
Lee `app_user`, `space_assignment` y `user_session` (migración `V1_03`); aún no escribe en ellas. Resolución mínima de lectura (LOTE-F1-05): `SessionDirectory` busca `sha256(cookie __Host-session)` en `user_session` (no revocada, no vencida, cuenta activa) y entrega el `Actor`; `ScopedSpaceAccessPolicy` implementa `SpaceAccessPolicy`: espacio inexistente o no activo → 404 para quien no es `admin`; activo fuera de la asignación de un `operator` o de los roles de la operación → 403; `admin` global; `user` lee los espacios activos. El ingreso y la renovación son de F2. Desde LOTE-F1-06 `SessionDirectory` también implementa `SessionAssurance` (de `shared`): `totpRecent(token)` responde si la sesión vigente tiene `mfa_verified`; así `devices` pide el TOTP reciente del corte manual sin leer `user_session`.

## 4. Eventos
Ninguno publicado ni consumido todavía. Las relaciones previstas están en `docs/architecture/c4-components.md`.

## 5. Invariantes que protegerá
Protegerá que ninguna ruta salvo las tres permitidas sea anónima (INV-05) y que el rol y el alcance se evalúen siempre en el servidor.

## 6. Pruebas
`SpaceAccessTest` (INV-05, DLT-037: 401, 200, 403, 404 por borrador o inexistente, admin global) y `ModuleBoundariesTest` (CP-03).

## 7. Decisiones
D-02 (monolito modular), RNF-22 (fronteras verificadas); D-09, D-11. Dibujo de las dependencias: `docs/architecture/c4-components.md`.
