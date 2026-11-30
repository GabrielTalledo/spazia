# Módulo `identity`

**Estado.** Implementado en LOTE-F2-03 (ingreso OIDC, sesiones, TOTP, administración de usuarios y listas de acceso, sesiones de prueba, preferencias). En F3 se suman la exportación de datos y la baja verificada (derechos ARCO; ver «F3 · Derechos ARCO»). Pendientes: límites de tasa de §2.7 (DLT-028) y caché de rol ≤ 5 s con NOTIFY.

## 1. Responsabilidad
Ingreso, sesiones, usuarios, roles, asignación a espacios y preferencias de apariencia. Fuente: 06 §3, D-09, D-11, SD-11, DLT-027, DLT-028. Qué no hace: no lee tablas de otro módulo ni usa clases de `internal` ajenas.

## 2. API y dependencias
Dependencias permitidas (`@ApplicationModule`): `shared`, `shared :: web`, `space`, `audit` (CP-03 las verifica). Rutas (todas en `identity/internal`):
- `AuthController`: `GET /auth/login` (OIDC con PKCE, cookie temporal firmada `__Host-oidc`), `GET /auth/callback`, `DELETE /api/v1/auth/sessions/current`, `POST /api/v1/auth/totp-enrollment`, `POST /api/v1/auth/sessions/totp`.
- `MeController`: `/api/v1/me` (GET y DELETE, baja ARCO verificada) y `/api/v1/me/data-export` y `/api/v1/me/preferences` (FE-95, versión optimista, 409 `version_conflict`).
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

## F3 · Derechos ARCO (LOTE-F3-06, SPEC-018 R6)
- **Exportar.** `GET /api/v1/me/data-export` (cualquier rol con sesión) devuelve una dirección vigente 10 min; con `download=true` entrega `mis-datos.json` (`DataExportController`, `PrivacyService.export`): perfil, asignaciones, preferencias, consentimientos, reservas, avisos, uso y conversaciones del asistente, sesiones y las últimas 1000 acciones auditadas. No incluye secretos del segundo factor. Deja la fila `identity.data.exported`.
- **Borrar.** `DELETE /api/v1/me` llama a `PrivacyService.eraseAndVerify` en una sola transacción: borra sesiones, factor, preferencias, asignaciones, avisos, consentimientos, preferencia de canal, reglas de destinatario, conversaciones (los mensajes caen en cascada) y llamadas del asistente; desasigna sus tareas; anonimiza la cuenta; y comprueba con `verify` que no quede ninguna fila personal ni correo o nombre. Si queda un residuo, lanza y todo se revierte (CP-29). Las reservas no se borran: se conservan 12 meses y las purga `operations` (03 §8).
- **Frontera.** `PrivacyService` consulta con SQL tablas de `notification` y `assistant` (`identity` no declara esas dependencias). Es un desvío conocido que `ModuleBoundariesTest` no detecta por ser acceso SQL; el inventario de 03 §8 lo hace explícito y `PrivacyArcoTest` lo ejerce.

- **Plazos publicados.** `RetentionPolicyController` expone el catálogo de plazos de conservación; incluye las incidencias cerradas (730 días, SPEC-029), que borra la purga de `operations`.

Pregunta de defensa: **¿cómo se sabe que la baja no dejó datos?** La misma transacción cuenta las filas de la persona en las once tablas del inventario y exige cero; `PrivacyArcoTest` siembra datos en las tablas del inventario, exporta, borra y comprueba el vacío.

## F4 · Interruptores de plataforma y espacios favoritos (LOTE-F4-01 y LOTE-F4-02; SPEC-019, SPEC-021)
- **Interruptores** (FE-84): `FeatureSwitch` enumera `ai`, `ai_assistant`, `ai_report_summary`, `ai_daily_ops`, `email`, `public_api`, `webhooks` e `instant_view` (tabla global `feature_switch`, `V202611281010__identity_f4.sql`). `GET|PUT /api/v1/feature-switches[/{key}]` ([`FeatureSwitchController`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/identity/internal/switches/FeatureSwitchController.java)) es solo de `admin` y el cambio exige TOTP reciente (403 `totp_required`). [`FeatureSwitchService`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/identity/internal/switches/FeatureSwitchService.java) implementa el puerto de lectura `FeatureSwitches` (caché por réplica acotada a 5 s; un `ai_*` vale solo si también está encendido `ai`) y `FeatureSwitchWriter` (`identity :: query`) para que otro módulo cambie un interruptor con la misma auditoría (`identity.feature_switch_changed`) y el evento `FeatureSwitchChanged`. Lo consumen `assistant`, `notification` e `integration`.
- **Espacios favoritos** (FE-99, FE-29): `GET|PUT /api/v1/me/favorite-spaces` (`FavoriteSpacesController`) reemplaza la lista completa, hasta 6, solo entre espacios visibles (INV-05) y bajo el bloqueo de la fila de la persona; un favorito que deja de ser visible se omite sin borrarse. Tabla `favorite_space` con `ix_favorite_space_space`. El puerto público `FavoriteSpaces` da a `notification` la audiencia de un aviso por espacio. Prueba: `FavoriteSpacesApiTest`.
- **Nombres visibles**: `JdbcUserNames` implementa `shared.UserNames` (FE-66) leyendo `app_user`; una cuenta anonimizada ya guarda su nombre sustituto.

Preguntas de defensa:
1. **¿Por qué apagar `ai` apaga también el asistente y los resúmenes?** Porque el valor efectivo de cada `ai_*` es el propio y el general; un solo interruptor detiene todo gasto de IA sin tocar el resto de la plataforma (INV-09).
2. **¿Cuánto tarda en notarse un cambio de interruptor con varias réplicas?** Como máximo 5 s: la caché por réplica no puede configurarse por encima de ese límite y la réplica que hace el cambio la vacía de inmediato.

## F4 · Nombre visible de las cuentas operativas (LOTE-F4-08)
[`TestSessionOrder`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/identity/internal/TestSessionOrder.java) asigna a la cuenta de cada rol un nombre para personas (`displayName`: «Administración», «Operación» o «Visitante») en lugar de un rótulo interno, y al emitir una sesión corrige con un `UPDATE` el nombre de las cuentas ya creadas (constitución, regla 10). El emisor, el sujeto, el correo `*.invalid` y la marca `is_test_account` no cambian, de modo que la cuenta sigue identificada como operativa en la base aunque la interfaz no lo muestre. Sin prueba automatizada propia [NO VERIFICADO por prueba].

Pregunta de defensa: **¿ocultar el rótulo no confunde una cuenta operativa con una real?** No en el servidor: `is_test_account` y el emisor `urn:spazia:test-account` la distinguen (`ck_app_user_test_account`, sesiones ≤ 2 h); solo el texto visible deja de exponer un término interno.

## F6 · Fuentes y fondos (LOTE-F6-01, FE-95, FE-206)
`/api/v1/me/preferences` admite las fuentes y los fondos nuevos sin cambio de código: `PreferenceSchema` lee los valores permitidos del contrato empaquetado. Los fondos viven en `frontend/src/backdrops/`; si se retiran, el contrato conserva los valores y la interfaz muestra «Ninguno» (SPEC-004 §2.4.1).

## F5 · Cimientos (LOTE-F5-01)
[`FeatureSwitch`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/identity/FeatureSwitch.java) suma los interruptores `telegram` (encendido por omisión) y `sensorthings_facade` (apagado por omisión, ADR-0026: la fachada responde 404 mientras lo esté), sembrados por [`V202611291070`](../../../backend/src/main/resources/db/migration/identity/V202611291070__identity_f5.sql). El lote del tablero agrega además a [`RetentionPolicyController`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/identity/internal/privacy/RetentionPolicyController.java) el plazo de las incidencias cerradas: 730 días, con purga programada (RNF-14).

**Pregunta de defensa.** **¿Por qué la fachada nace apagada?** Porque abre una superficie de lectura nueva; se activa solo por decisión del administrador (SD-14).
