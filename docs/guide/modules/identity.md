# Módulo `identity`

**Estado.** Implementado en LOTE-F2-03 (ingreso OIDC, sesiones, TOTP, administración de usuarios y listas de acceso, sesiones de prueba, preferencias). Pendientes: límites de tasa de §2.7 (DLT-028), caché de rol ≤ 5 s con NOTIFY y `GET /api/v1/me/data-export`.

## 1. Responsabilidad
Ingreso, sesiones, usuarios, roles, asignación a espacios y preferencias de apariencia. Fuente: 06 §3, D-09, D-11, SD-11, DLT-027, DLT-028. Qué no hace: no lee tablas de otro módulo ni usa clases de `internal` ajenas.

## 2. API y dependencias
Dependencias permitidas (`@ApplicationModule`): `shared`, `shared :: web`, `space`, `audit` (CP-03 las verifica). Rutas (todas en `identity/internal`):
- `AuthController`: `GET /auth/login` (OIDC con PKCE, cookie temporal firmada `__Host-oidc`), `GET /auth/callback`, `DELETE /api/v1/auth/sessions/current`, `POST /api/v1/auth/totp-enrollment`, `POST /api/v1/auth/sessions/totp`.
- `MeController`: `/api/v1/me` (GET y DELETE, baja ARCO) y `/api/v1/me/preferences` (FE-95, versión optimista, 409 `version_conflict`).
- `UsersController`: usuarios, roles y asignación a espacios (solo `admin`; las escrituras exigen TOTP vigente; revocan sesiones y cierran SSE).
- `AccessListsController`: dominios y correos permitidos (lectura `admin`; escritura con TOTP y auditoría).
- `TestSessionOrder`: orden operativa de sesiones de prueba (SD-11, ADR-0011), sin ruta HTTP.

## 3. Sesiones y segundo factor
Cookie opaca `__Host-session` (HttpOnly, Secure, SameSite=Lax); en base solo `sha256`. Inactividad 8 h (deslizante), absoluta 7 d usuario y 12 h personal, máximo 5 por persona, rotación del identificador al validar TOTP. El administrador ingresa con `totp_pending` (rol interno `totp_pending`: solo puede inscribir y verificar el factor). TOTP RFC 6238 (SHA-1, 6 dígitos, ventana ±1), sin repetir paso, 5 fallos bloquean 15 min (429), 10 códigos de recuperación de un solo uso (se guardan como hash). «Reciente» = verificado hace ≤ 10 min (`SessionAssurance.totpRecent`).
Decisión de ingreso (`LoginService`): identidad anclada en (emisor, sujeto); correo verificado obligatorio; admin semilla solo si no hay admin activo y el correo coincide con `spazia.identity.seed-admin-email`; luego dominio efectivo (`hd` o `gmail.com`) o correo permitido; si no, rechazo o pendiente según `pending-mode`.

## 4. Tablas
`app_user`, `space_assignment`, `user_session` (+ `totp_pending`, `mfa_verified_at`, migración `V202611261110`), `totp_factor`, `allowed_domain`, `allowed_email`, `user_preference`. Cuentas de prueba: emisor `urn:spazia:test-account` (`ck_app_user_test_account`) y sesiones `is_test` de ≤ 2 h (`ck_user_session_test_ttl`).

## 5. Configuración y secretos
`spazia.identity.*` en `application.yml`. El secreto del cliente OAuth llega solo por `SPAZIA_OIDC_CLIENT_SECRET`; las claves de cifrado del factor y de firma del estado, por `SPAZIA_TOTP_KEY` y `SPAZIA_STATE_KEY`. Procedimiento: `docs/runbooks/identity-secrets.md`. Sin claves, el proceso genera claves efímeras y avisa (solo desarrollo).
Sesiones de prueba: `--spring.main.web-application-type=none --spazia.identity.issue-test-sessions=true --spazia.identity.test-sessions-dir=<dir fuera del repositorio>`; escribe `<rol>.json` (permisos 600) y nunca imprime los identificadores.

## 6. Eventos y auditoría
Sin eventos de dominio. Auditoría (`AuditTrail`): `identity.user.created|updated`, `identity.assignments.set`, `identity.allowed_domain|allowed_email.added|removed`, `identity.totp.locked|recovery_used`, `identity.access.denied` (R13), `identity.admin.seeded`, `identity.account.anonymized`, `identity.test_session.issued`.

## 7. Invariantes y pruebas
INV-05 (rol y alcance siempre del servidor): `SpaceAccessTest`; PV-07(a), revocación, restricciones de cuenta de prueba, orden de sesiones de prueba y preferencias: `IdentityAdminTest`; CP-28 local y puerta TOTP con bloqueo: `OidcLoginTest` (proveedor doble que entrega afirmaciones ya validadas; la firma/nonce de `OidcProvider` no se ejerce en la prueba, [NO VERIFICADO] contra un proveedor real); fronteras: `ModuleBoundariesTest`.

## 8. Decisiones
D-02, RNF-22, D-09, D-11, SD-11/ADR-0011, DLT-027, DLT-028. `/auth/callback` queda exento del control de parámetros no declarados (el proveedor añade `scope`, `authuser`, `prompt`). Dibujo de las dependencias: `docs/architecture/c4-components.md`.

## F2 · Verificación en el entorno desplegado
Las sesiones de prueba por rol se emiten con una orden operativa dentro de la instancia, sin ruta HTTP (ADR-0011, SD-11): el TOTP no se omite y los identificadores van a parámetros cifrados. El ingreso OIDC real de producción sigue [NO VERIFICADO] hasta registrar la fila EV-### correspondiente.

## Preguntas de defensa
1. **¿Por qué no hay ruta HTTP para sesiones de prueba?** Una ruta así, ante un fallo de autorización, entregaría sesiones reales; la orden operativa no expone superficie (ADR-0011).
2. **¿Por qué las acciones del administrador exigen TOTP reciente?** D-13: una sesión robada no basta para cambiar roles o listas de acceso.
