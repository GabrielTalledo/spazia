# Módulo `shared`

**Estado.** Cadena web, errores y salud desde el esqueleto (SPEC-005); utilidades de lectura y flujo en vivo (F1); métricas y registro (F3); evento `WebhookDisabled` (LOTE-F4-05); filtro de registro de la vista instantánea, puerto `UserNames`, auditoría del sistema por `AuditRequested` y permisos de lectura para la copia lógica (LOTE-F4-07).

## 1. Responsabilidad
Núcleo transversal: errores RFC 9457, correlación, cabeceras seguras, verificación de `Origin` y anti-CSRF, control de contrato y la salud (`getHealth`). No depende de ningún módulo (`allowedDependencies = {}`) para que cualquiera pueda usarlo sin crear ciclos. No decide la autorización real: la pregunta por rol y espacio la responde `identity` a través de los puertos de §2.

## 2. API
- Pública (`shared/web/`): `ProblemFactory` (arma y escribe un `Problem` con título en español del componente del contrato, `correlation_id` y sin trazas), `Problem` y `FieldIssue`.
- Pública (paquete raíz, LOTE-F1-04): `SpaceAccessPolicy.check(spaceId, allowedRoles)` → `ALLOWED`, `FORBIDDEN` (403) o `NOT_VISIBLE` (404), la pregunta «¿puede este actor tocar este espacio?» que usan los controladores (primero FE-82 en `space`). La implementa `identity` (`ScopedSpaceAccessPolicy`). `shared` también publica `SessionResolver` (cookie `__Host-session` → `Actor`, que implementa `identity`) y su filtro `SessionFilter` deja al actor en el contexto de seguridad antes del filtro de contrato (401 sin sesión).
- Pública (paquete raíz, LOTE-F1-06): `SessionAssurance.totpRecent(sessionToken)`, la garantía de TOTP reciente de la sesión (en F1 equivale a `mfa_verified`); la implementa `identity` y la usa `devices` para cortar y reactivar nodos. `LiveStateNotifier.commandChanged(space, data)` avisa cada transición de una orden y llega al panel como evento SSE `command` (sin ventana de unión).
- Persistencia de eventos (LOTE-F1-06): `event_publication` (migración `V202611251301`) guarda los eventos de Modulith hasta que se completan.
- Interna (`shared/internal/`): `ChainFilters` (los filtros), `SecurityConfig` (los registra), `ContractRegistry` (qué operaciones declara el OpenAPI), `GlobalExceptionHandler`, `HealthController` y `SecurityProperties`.
- `GET /api/v1/health` (`getHealth`) → 200, `Cache-Control: no-store`, `{"status":"ok"}`, sin sesión y sin datos de la plataforma.

## 3. Tablas
Sin tablas de dominio propias. Su migración `V1_01__shared_init.sql` (`backend/src/main/resources/db/migration/shared/`) deja lo común a todos los módulos, entre ello el auxiliar temporal `spazia_schedule()` (§5.2).

## 4. Eventos
`shared` aloja tipos de eventos que cruzan módulos sin crear dependencias hacia el publicador, como `AuditRequested` (F2) y `WebhookDisabled` (F4). El `correlation_id` se propaga por el atributo de la petición, la cabecera `X-Correlation-Id` y el registro (MDC).

## 5. Cómo fluye: la cadena de filtros (SPEC-005 §2.2)
Orden fijo: lo barato y sin estado primero, y nada se despacha sin pasar la defensa.

```mermaid
flowchart LR
  P[Petición] --> F1["1 Cabeceras de seguridad<br/>y no-store en /api y /auth"]
  F1 --> F2["2 correlation_id<br/>(traceparent válido o nuevo)"]
  F2 --> F3["3 Secreto de origen CDN<br/>(apagado por propiedad)"]
  F3 --> F4["4 Origin y anti-CSRF<br/>(POST, PUT, PATCH, DELETE)"]
  F4 --> F5["5 Contrato: 401 sin sesión"]
  F5 --> F6["6 Parámetros no declarados: 400"]
  F6 --> F7["7 Despacho; sin manejador: 404"]
```

Decisión R4 sobre R7: una ruta bajo `/api/` que no coincide con ninguna operación del contrato no pasa por el 401 del paso 5 y termina en 404 `Problem`, con o sin sesión. Motivo: el contrato OpenAPI es público, así que ese 404 no filtra nada, y R4 es más específica que R7, que rige solo sobre rutas del contrato. Consecuencia: `/auth/login` y `/auth/callback` responden 404 hasta que existan (F1). En los métodos que cambian estado, sin sesión y sin *token* el CSRF va antes y responde 403; en GET responde 401. Un método no declarado en una ruta existente también responde 404 [SUPUESTO].

### 5.1 Filtro de origen `X-Origin-Verify` (R16, INV-14)
La API solo debe alcanzarse a través de la CDN. La CDN agrega a cada petición hacia el origen la cabecera secreta `X-Origin-Verify`; el paso 3 de la cadena (`OriginSecretFilter` en `ChainFilters`) responde 403 `Problem` si el valor no coincide con el vigente ni con el anterior. Aceptar dos valores permite rotar el secreto sin cortar el servicio: primero se publica el nuevo en el núcleo, luego en la CDN, y al final se retira el anterior.
- **Comparación en tiempo constante** (`MessageDigest.isEqual`), para no filtrar el secreto por diferencias de tiempo.
- **Falla cerrada.** Si el filtro está activo y el secreto falta o está vacío, ningún valor coincide y toda petición recibe 403; un error de configuración nunca abre la API.
- **Sin ruta exenta.** Ni siquiera `/api/v1/health`: la sonda sintética (F1) consulta la entrada pública a través de la CDN, que pone la cabecera, y no conoce el secreto (03 D-13, SPEC-003 §2.10). Las comprobaciones locales del contenedor usan el puerto de gestión en 127.0.0.1.
- El encendido real en `prod` (grupo de seguridad limitado a la CDN y secreto activo) lo verifica PV-07 (h) en F1.

### 5.2 Base de datos: *bootstrap*, Flyway y soporte de pruebas (LOTE-F1-02, SPEC-006 R37 a R44)
- **Bootstrap fuera de Flyway.** `db/bootstrap/bootstrap.sql` (idempotente) crea las extensiones (`pg_partman`, `pg_cron`) y los roles, sin contraseñas. Motivo: esas extensiones exigen superusuario y Flyway corre como `spazia_owner`, que no lo es (ADR-0002). Las contraseñas las aplica `infra/local/postgres/initdb/02-passwords.sh` desde variables de entorno.
- **Dos roles.** Flyway migra como `spazia_owner`; la aplicación usa `spazia_app` (`application.yml`, por variables de entorno). Así el código en ejecución no puede alterar el esquema.
- **Quince migraciones, una por módulo** (`V1_01` a `V1_15`, orden de `data-model.md` §8). `spazia_schedule()` agenda trabajos en `pg_cron` solo si existe el esquema `cron`; se retira en `V1_15`. Existe porque `pg_cron` mantiene una sesión fija en su base y bloquea `CREATE DATABASE … TEMPLATE` (MEDIDO), y las pruebas necesitan clonar la base.
- **Soporte de pruebas** (`backend/src/test/java/pe/edu/pucp/tesis/support/`): `TestDatabase` levanta un único contenedor PostgreSQL con Testcontainers, migra una base plantilla y entrega una base clonada por clase de prueba; `DatabaseContextInitializer` (registrado en `META-INF/spring.factories`) apunta el contexto de Spring a esa base. Motivo, X-21: compartir una base entre clases producía *deadlocks* de `TRUNCATE`; una base por clase los elimina.
- **Pruebas de esquema** en `shared/schema/` (R2 a R44): restricciones, claves foráneas compuestas, idempotencia, exclusión, bitácora de auditoría, particiones, retención, aislamiento y planes `EXPLAIN`.

### 5.3 Flujo en vivo (LOTE-F1-05, SPEC-006 R21, 03 D-08)
- **API pública:** `LiveStreams` (`closeUser`, `closeSpace`, cierre en menos de 5 s) y `LiveStateSource` (la implementa `telemetry` para entregar las condiciones vigentes; sin implementación, el evento `state` lleva solo `space_id` y `version`).
- **Piezas internas:** `LiveListener` (conexión JDBC propia con `LISTEN spazia_live`, espera de 500 ms, reconecta y pide `resync` tras 45 s sin avisos), `LiveHub` (reparte por espacio: primer evento inmediato y ventanas de 1 s; latido `NOTIFY` y latido SSE cada 15 s; autoriza cada entrega con `SpaceAccessPolicy`), `StreamController` (`GET /api/v1/stream`, `Cache-Control: no-store`, `retry` aleatorio de 2000 a 5000 ms, `id` = versión).
- **Reanudación:** con `Last-Event-ID` se envía el estado vigente de cada espacio permitido cuya versión (`updated_at` en microsegundos) es mayor.
- **Propiedades** (`spazia.live.*`): `notify-heartbeat-seconds` (15; 0 lo apaga), `stale-seconds` (45), `window-millis` (1000), `sse-heartbeat-seconds` (15).
- **Pruebas:** `LiveReplicasTest` (dos contextos de Spring sobre la misma base: la ingesta de una réplica llega al cliente de la otra; reanudación y alcance; `closeUser`; p95 ingesta→evento de 200 ingestas) y `LiveResyncTest` (`resync` y latido). Usan MockMvc: en este equipo Tomcat no abre sockets de bucle local.

## 6. Invariantes que protege
- INV-05: ninguna ruta salvo `/auth/login`, `/auth/callback` y `/api/v1/health` es anónima; CP-02 recorre las operaciones del contrato (120 desde la versión 1.1.0 del contrato, con el *webhook*) y comprueba que solo esas tres lo son.
- R8: todo error es un `Problem` válido contra el esquema, sin trazas ni nombres de clases.
- RNF-22: CP-03 verifica las fronteras de los 16 módulos en cada compilación.
- INV-02, INV-03 y el aislamiento por `space_id`: las pruebas de esquema comprueban en la base las unicidades, exclusiones y claves compuestas (§5.2).
- INV-14: el origen solo atiende peticiones que traen la cabecera secreta de la CDN, sin rutas exentas (§5.1).

## 7. Pruebas
- `SkeletonProblemTest` (3) y `ModuleBoundariesTest` (2): `./mvnw -B -ntp verify` en `backend/` con el JDK 21 → 5 pruebas, 0 fallas (MEDIDO en el lote; fila EV-### pendiente).
- Filtro de origen (LOTE-F0-07): `OriginSecretEnabledTest` (sin cabecera 403; con el valor vigente o el anterior 200), `OriginSecretDisabledTest` (desactivado no exige cabecera) y `OriginSecretFailClosedTest` (activo sin secreto 403), en `backend/src/test/java/pe/edu/pucp/tesis/spazia/shared/`. `./mvnw -B -ntp verify` → 8 pruebas, 0 fallas (MEDIDO en el lote; sin fila EV).
- Escenarios de aceptación protegidos: CP-02 (11 casos) y CP-03 (7 casos). CP-03 7/7 en la CI del PR #4 (MEDIDO, EV-008). CP-02 arranca el servidor por un puerto y en ese equipo Tomcat no puede abrir sockets de bucle local; corre y está en verde en la CI de Linux (tras e8511af y 1f17445), no en el equipo.

## Utilidades de lectura (LOTE-F1-05)
`Lttb` (reducción de series a ≤ 500 puntos conservando extremos), `ETags` (resumen del contenido, comparación con `If-None-Match` y respuesta 200/304), `SeriesCache` (Caffeine; invalidación tras confirmar la transacción de la ingesta), `Cursor` (cursor opaco `(ts, id)` para las listas de LOTE-F1-06) y `OccupancyView`/`OccupancySnapshot` (puerto que `occupancy` implementa y `telemetry` consume sin crear una arista entre módulos).

## 8. Decisiones
LOTE-F1-02: *bootstrap* fuera de Flyway, una migración por módulo, una base por clase de prueba (X-21); ver `.dev/tesis/BITACORA_DISENO.md`. D-02, RNF-22, SPEC-005 §2.2 (orden de la cadena), SPEC-003 §2.6 (cabeceras y rechazo de parámetros), R16 de SPEC-003 (secreto de origen). El controlador de `getHealth` vive aquí [SUPUESTO] porque no depende de otro módulo.

## Preguntas de defensa
1. **¿Por qué el CSRF se evalúa antes que la sesión?** Es una comprobación sin estado y barata; rechaza antes de consultar nada. Por eso un POST anónimo sin *token* recibe 403 y un GET anónimo recibe 401.
2. **¿Por qué una ruta desconocida da 404 y no 401 si no hay sesión?** R4 es más específica que R7; el contrato es público, de modo que el 404 no revela nada. R7 rige solo para rutas del contrato.
3. **¿Cómo se prueba que nada es anónimo por descuido?** CP-02 recorre todas las operaciones del contrato sin sesión y exige que únicamente las tres permitidas respondan sin 401.
4. **¿Cómo se evitan ciclos entre módulos?** Cada módulo declara `allowedDependencies` (igual a `modules.md` §3) y `ApplicationModules.verify()` corre en cada `verify`; `shared` no depende de ninguno.
5. **¿Por qué un 400 por parámetro no declarado?** Un parámetro que el contrato no declara suele ser un error del cliente; rechazarlo evita que se ignore en silencio (SPEC-003 §2.6). Ver `ChainFilters`.
6. **¿Cómo se impide que alguien llame a la API saltándose la CDN?** El filtro de origen exige la cabecera secreta que solo pone la CDN y responde 403 sin ella; si falta el secreto en la configuración, falla cerrado. Ver `OriginSecretFilter` en `shared/internal/ChainFilters.java` y `OriginSecretFailClosedTest`.

7. **¿Por qué las pruebas de esquema usan una base clonada por clase?** Compartir base daba *deadlocks* de `TRUNCATE` (X-21); clonar una plantilla ya migrada es rápido y aísla. Ver `TestDatabase` y `IsolationSchemaTest`.
8. **¿Por qué los roles y las extensiones no los crea Flyway?** `pg_partman` y `pg_cron` requieren superusuario y Flyway corre como `spazia_owner`. Ver `db/bootstrap/bootstrap.sql`.

Código: `backend/src/main/java/pe/edu/pucp/tesis/spazia/shared/`; base: `backend/src/main/resources/db/`; pruebas: `backend/src/test/java/pe/edu/pucp/tesis/support/` y `.../shared/schema/`.

> Contrato 1.4.0 (a0e443c): se añadió la serie de latidos y el nombre del nodo a las respuestas; este módulo cambió en consecuencia (ver a0e443c). Sin cambio de reglas ni de invariantes.

## F2 · Cambios
- `AuditRequested` (DLT-019): los módulos que solo dependen de `shared` solicitan auditoría y `audit` la escribe de forma síncrona, en la transacción del publicador.
- `Problem` y `ProblemFactory` admiten un código de error opcional; `LiveHub`, `LiveListener` y `LiveNotifier` retransmiten también los cambios de alertas y de espacios por el flujo en vivo; `ChainFilters` y `HopLog` ajustan la correlación de la cadena.

Pregunta de defensa: **¿por qué la auditoría viaja como evento y no como llamada a `audit`?** Para que los módulos de bajo nivel no dependan de `audit` (sin ciclos) y el registro siga atado a la misma transacción.

## F3 · Métricas y SLO (LOTE-F3-07)
- `shared/metrics` (interfaz nombrada `metrics`): `PlatformMetrics` registra en Micrometer la latencia y los 5xx de la API (`ApiTimingFilter`) y el retraso de la ingesta en ventanas móviles (`RollingWindow`); `PlatformHealthService` arma `getPlatformHealth` (`/api/v1/platform-health`, solo admin) con los SLO de D-19, RNF-01 y RNF-08 (c). Metas en `spazia.metrics.slo.*` (`SloProperties`); latencia y errores son [SUPUESTO] hasta PV-03.
- Otros módulos aportan cifras con `PlatformSignals` y el estado de alarmas y sonda con `ExternalHealthSource`; sin implementación, la métrica es `null` (INV-03), nunca 0.
- `shared/metrics/backup` (FE-97, DLT-008, CP-30): `getBackupStatus` (`/api/v1/backups`) lee el depósito de respaldos (`S3BackupCatalog`; sin `SPAZIA_BACKUP_BUCKET`, todo «missing») y la réplica externa (DAT-01); `pitr_latest_restorable` queda `null` porque el núcleo no consulta RDS. `/api/v1/backup-drills` registra y cierra ensayos: 400 por forma, 422 si «passed» no trae RTO ≤ 30 min y RPO ≤ 5 min o el fin no cuadra con el resultado, 409 si ya estaba cerrado; cada cambio se audita con `AuditRequested`. La tabla `backup_drill` es de la migración de `operations`; vive aquí porque en F3 `operations` no admitía `shared :: web` (desde LOTE-F4-07 sí lo admite, para el plan de mantenimiento, pero el código de respaldos no se movió).
- Pruebas: `PlatformHealthServiceTest`, `BackupStatusServiceTest`, `BackupDrillRulesTest`.

Pregunta de defensa: **¿por qué un SLO sin dato tiene `met = null`?** Declarar «cumplido» o «incumplido» sin muestras suficientes sería una cifra inventada; la vista muestra «sin dato».

## F3 · Registro de la aplicación (LOTE-F3-06)
`shared/logging` (interfaz nombrada `logging`): `AppLogAppender` recoge cada mensaje desde el nivel INFO y lo entrega a `AppLogWriter`, que escribe `app_log` por lotes con una cola acotada de 10 000 (si se llena, descarta y cuenta; si la base falla, vuelca a la salida estándar). `TraceIds` deriva el `correlation_id` del trace-id del `traceparent`. La consulta vive en `audit` (`/app-logs`). Prueba: `AuditAndAppLogApiTest`. Migración `V202611271410` (columna `space_id`, índices y `maintain_log_partitions()`).

Pregunta de defensa: **¿por qué escribir los registros desde un hilo aparte?** Porque registrar no debe retrasar la petición ni caerla si la base falla; la pérdida posible se acota (cola finita) y se mide.

## F4 · Evento de integración y registro sin imágenes
- [`WebhookDisabled`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/shared/WebhookDisabled.java) (webhook, espacio, fallos consecutivos y hora): lo publica `integration` y lo oye `notification` (LOTE-F4-05).
- [`BinaryPayloadFilter`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/shared/logging/BinaryPayloadFilter.java), declarado en `logback-spring.xml`: descarta todo registro del paquete de la vista instantánea con datos binarios o un texto de 4 KB o más (INV-07, LOTE-F4-07). Protege solo ese paquete.

- [`UserNames`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/shared/UserNames.java) (LOTE-F4-07, FE-66): entrega el nombre visible de varias personas a la vez; lo implementa `identity` (`JdbcUserNames`, que lee `app_user`) y lo usa `space` para mostrar quién publicó cada zona sin leer esa tabla ni depender de `identity`. Una cuenta anonimizada ya guarda su nombre sustituto.
- [`AuditRequested`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/shared/AuditRequested.java) admite ahora `actorId` nulo: el oyente de `audit` (`AuditRequestListener`) lo registra como acción del sistema (`AuditTrail.system`) y no de una persona. Primer uso: `occupancy` audita la sesión de validación que falla por versión de zonas.
- Migración `V202611281150__shared_f4.sql` (LOTE-F4-01): amplía los alcances admitidos de `rate_bucket` con `snapshot_hour` y `snapshot_day` (límites de la vista instantánea) y `webhook_admin` (pruebas y reenvíos de *webhooks*).
- Migración `V202611292023__shared_booking_rate_scope.sql` (LOTE-F5-02, DPR-088 d): agrega el alcance `booking_user` (10 escrituras por minuto en inscripciones, series y aceptación de ofertas de `booking`) y conserva los anteriores. Una línea que vuelva a redefinir ese CHECK debe incluir `booking_user`.
- Migración `V202611281800__shared_logical_dump_grants.sql`: lecturas que necesita el rol de la aplicación para la copia lógica de `operations` (historial de Flyway, plantillas de `pg_partman` y privilegios por omisión). Ver [`operations.md`](operations.md).

```mermaid
flowchart LR
  I[integration] -->|publica| E[shared.WebhookDisabled] -->|oye| N[notification]
  S[space] -->|UserNames| ID[identity]
  O[occupancy] -->|AuditRequested sin actor| A[audit: acción del sistema]
```

El diagrama muestra que los puertos y eventos de `shared` invierten la dependencia: quien consume no conoce al módulo que implementa.

## F4 · Errores del cliente y arranque sin usuario generado (LOTE-F4-08)
- `GlobalExceptionHandler` responde 415 a un `Content-Type` no admitido y 406 a un `Accept` que no se puede servir, en lugar de un 500; `ProblemFactory` suma sus títulos en español y el contrato declara la respuesta `UnsupportedMediaType` (OpenAPI 1.15.0).
- El error no controlado se registra con el método y el patrón de la ruta, no con la URL, porque esta puede llevar credenciales de un solo uso.
- El núcleo excluye la configuración automática del usuario en memoria de Spring Boot (`SpaziaApplication`): la sesión es propia (SPEC-003) y la contraseña generada se escribía en los registros al arrancar. Prueba: [`NoGeneratedUserTest`](../../../backend/src/test/java/pe/edu/pucp/tesis/spazia/shared/internal/NoGeneratedUserTest.java).

## Preguntas de defensa · F4
1. **¿Por qué el tipo del evento no está en `integration`?** Obligaría a `notification` a depender de él; la regla es que nadie depende de `integration`. Ver [`WebhookDisabled`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/shared/WebhookDisabled.java).
2. **¿Basta el filtro de registro para cumplir INV-07?** No: es la última defensa. La principal es que la imagen no se persiste ni se pasa al registro. Ver [`BinaryPayloadFilter`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/shared/logging/BinaryPayloadFilter.java) y [`SnapshotLogSweepIT`](../../../backend/src/test/java/pe/edu/pucp/tesis/spazia/devices/internal/instant/SnapshotLogSweepIT.java).
3. **¿Qué ocurre si el proceso cae antes de que el oyente avise?** La publicación queda incompleta en `event_publication` y hoy no se reenvía; es un límite abierto, detallado en [`notification.md`](notification.md).
4. **¿Cómo muestra `space` el nombre de quien publicó una zona sin leer `app_user`?** Pide los nombres por el puerto `UserNames`, que implementa `identity`; la tabla sigue siendo de un solo dueño. Ver [`UserNames`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/shared/UserNames.java) y [`ZoneController`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/space/internal/ZoneController.java).
5. **¿Por qué no se registra la URL de una petición que falla?** Puede contener una credencial de un solo uso; el método y el patrón de la ruta bastan para diagnosticar. Ver [`GlobalExceptionHandler`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/shared/internal/GlobalExceptionHandler.java).

## F5 · Alcance `template_write` (LOTE-F5-07)
La migración `V202611292330__shared_template_write_scope.sql` suma el ámbito `template_write` a `ck_rate_bucket_scope` (aditiva) para el límite de 30 escrituras por minuto y persona en las plantillas de espacio (DLT-028, `space`).

## F5 · Cimientos (LOTE-F5-01)
[`FixedWindowLimit`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/shared/FixedWindowLimit.java) concentra el límite de ventana fija sobre `rate_bucket` (DLT-028) en un solo `UPSERT`, de modo que dos réplicas no aceptan más que el límite y los módulos no copian la consulta. Cuando se supera, devuelve los segundos de espera. Los ámbitos nuevos de F5 se agregan con migraciones aditivas.

**Pregunta de defensa.** **¿Por qué el contador está en la base y no en memoria?** Porque en memoria cada réplica contaría por separado y el límite efectivo se multiplicaría.
