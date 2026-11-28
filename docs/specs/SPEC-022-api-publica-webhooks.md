# SPEC-022 · API pública de solo lectura y *webhooks* firmados

| Campo | Valor |
|---|---|
| **Fase** | F4 (contratos en LOTE-F4-01; implementación en LOTE-F4-05; nube en LOTE-F4-08) |
| **Estado** | especificada (sección «Contratos» cerrada) |
| **FE** | FE-87, FE-88 (absorbe FE-27, DLT-004) |
| **RF** | RF-22 |
| **RNF** | RNF-23, RNF-11 (consumo acotado), RNF-14 (sin datos personales) |
| **D** | D-23, D-16, D-13 (borde y caché), D-11 (alcance por espacio) |
| **INV** | INV-05, INV-14, INV-15 |
| **PV/CP** | CP-23, CP-12, PV-07 (a), (c), (h), (j) |
| **SD** | SD-09 (reintentos: 3 con espera exponencial) |
| **Deltas** | DLT-004, DLT-017, DLT-036, DLT-037 |
| **ADR** | ADR-0021 |

## 1. Requisitos

**Historias por rol.**
- Como `admin`, quiero crear una clave de cliente con alcance a ciertos espacios y una cuota, verla una sola vez y revocarla, para que el campus virtual consuma datos agregados sin acceso a nada más.
- Como `admin`, quiero registrar un *webhook* por espacio con los tipos de evento que interesan, probarlo, ver sus entregas y reenviar una fallida, para que un sistema externo reciba avisos sin sondear.
- Como sistema externo, quiero verificar la firma y deduplicar por identificador, para confiar en el evento y procesarlo una sola vez.

**Requisitos (EARS).**
- **R1.** Cuando un `admin` crea un cliente de API, el sistema debe generar una clave de 256 bits de entropía, devolverla completa solo en esa respuesta y guardar únicamente su prefijo y su *hash* SHA-256.
- **R2.** Cuando se crea un cliente sin `space_ids` o con un espacio inexistente o archivado, el sistema debe responder 400 y no crear nada.
- **R3.** Cuando llega una petición a `/api/public/v1/**` sin `X-Api-Key`, con una clave desconocida o revocada, el sistema debe responder 401 sin indicar cuál de los tres casos ocurrió.
- **R4.** Cuando la clave viaja en la cadena de consulta (`api_key`, `key`, `apikey` o `token`), el sistema debe responder 400 y no autenticar, aunque la cabecera también esté presente.
- **R5.** Cuando la clave es válida pero le falta el alcance que la operación exige, el sistema debe responder 403.
- **R6.** Cuando la clave pide un espacio fuera de su lista o inexistente, el sistema debe responder 404 sin revelar si el espacio existe (DLT-037 c).
- **R7.** Cuando un cliente supera su cuota por minuto, el sistema debe responder 429 con `Retry-After` y las cabeceras `RateLimit-Limit`, `RateLimit-Remaining` y `RateLimit-Reset`; toda respuesta 2xx de la API pública también lleva esas tres cabeceras.
- **R8.** Cuando la API pública responde, el sistema debe entregar solo datos agregados (sin datos personales, sin identificadores de usuario ni de nodo, sin crudo del nodo) con `Cache-Control: no-store`, y un valor no medido como `null` (INV-03).
- **R9.** Cuando un cliente usa la API, el sistema debe actualizar `last_used_at` (con resolución de 1 min) y sumar la petición a su uso por hora, también las rechazadas con 429.
- **R10.** Cuando ocurre un evento de dominio de un tipo suscrito (alerta abierta o cerrada, reporte listo, ejecución de tarea terminada, cambio de estado del nodo), el sistema debe crear en la misma transacción del consumidor una entrega por cada *webhook* `active` del espacio del evento, con `event_id` único por evento, de modo que la reentrega del evento interno no duplique la entrega.
- **R11.** Cuando se envía una entrega, el sistema debe mandar un CloudEvent 1.0 en modo estructurado, firmado con HMAC-SHA256 sobre `<timestamp>.<cuerpo>` con el secreto del *webhook*, con las cabeceras `Webhook-Id`, `Webhook-Timestamp` y `Webhook-Signature`.
- **R12.** Cuando una entrega no recibe un 2xx en 10 s, el sistema debe reintentarla al menos 3 veces con espera creciente (60 s, 300 s y 1 800 s, ± 10 %) y, tras el cuarto intento fallido, marcarla `dead`.
- **R13.** Cuando un *webhook* acumula 10 entregas `dead` consecutivas, el sistema debe pasarlo a `disabled` y notificar a los `admin` por la plataforma.
- **R14.** Cuando se crea o modifica un *webhook*, o antes de cada intento, el sistema debe rechazar destinos que no sean `https` en el puerto 443, que resuelvan a cualquier dirección privada, de bucle, de enlace local, CGNAT, multidifusión, reservada o de metadatos (IPv4 e IPv6), y debe conectar a la dirección ya validada (sin nueva resolución); en la creación responde 400, en el envío registra `blocked_destination` sin reintentar.
- **R15.** Cuando el destino responde 3xx, el sistema no debe seguir la redirección y debe tratar el intento como fallido (`redirect`).
- **R16.** Cuando un `admin` crea un *webhook* o rota su secreto, el sistema debe mostrar el secreto una sola vez y guardarlo cifrado; la rotación invalida el anterior de inmediato.
- **R17.** Cuando un `admin` pide una prueba, el sistema debe crear una entrega del tipo `webhook.ping` por el mismo camino (firma, SSRF, reintentos).
- **R18.** Cuando un `admin` pide reenviar una entrega `dead` o `delivered`, el sistema debe crear una entrega nueva con el mismo `event_id` en el CloudEvent (para que el receptor deduplique) y un `webhook_delivery_id` nuevo.
- **R19.** Cuando un rol distinto de `admin` invoca una operación de clientes de API o de *webhooks*, el sistema debe responder 403; crear, rotar, borrar y revocar exigen TOTP vigente (`TotpRequired`).
- **R20.** Cuando se crea, revoca, rota o borra un cliente o un *webhook*, el sistema debe registrarlo en `audit_log` con actor y sin el secreto ni la clave.

**Criterios de aceptación.**
- **R1.** Dado un `admin` con TOTP, cuando crea un cliente, entonces la respuesta 201 trae `api_key` con formato `spz_<8>.<43>` y ningún `GET` posterior la devuelve; en la base solo hay `key_prefix` y `key_hash` de 32 B.
- **R2.** Dado `space_ids: []`, cuando se crea, entonces 400 con `errors[].field = space_ids`.
- **R3–R6.** Matriz CP-23: sin clave 401; clave revocada 401; clave en la consulta 400; sin `aggregates:read` en `/series` 403; espacio fuera de alcance 404; espacio inexistente 404 con el mismo cuerpo.
- **R7.** Dado un cliente con `quota_per_minute = 5`, cuando hace 6 peticiones en el mismo minuto, entonces la sexta recibe 429 con `Retry-After ≥ 1` y `RateLimit-Remaining: 0`; con dos réplicas el total aceptado no pasa de 5.
- **R8.** Dada cualquier respuesta 200 de la API pública, entonces valida contra `public-api` 1.1.0, lleva `Cache-Control: no-store` y no contiene claves `user_id`, `email`, `node_id` ni `msg_id`.
- **R10.** Dado un `AlertChanged` reentregado dos veces, cuando lo consume `integration`, entonces hay una sola fila por *webhook* (`uq_webhook_delivery_event`).
- **R11.** Dado el secreto y el cuerpo recibido, cuando el receptor de prueba recalcula `HMAC-SHA256(secret, timestamp + "." + body)`, entonces coincide con `v1,<base64>` de `Webhook-Signature`; con un byte cambiado no coincide.
- **R12.** Dado un receptor que responde 500 tres veces y 200 a la cuarta, entonces la entrega queda `delivered` con `attempts = 4` y 4 filas en `webhook_delivery_attempt`, con esperas ≥ 54 s, ≥ 270 s y ≥ 1 620 s (reloj inyectado en la prueba).
- **R14.** Dados destinos `http://…`, `https://127.0.0.1`, `https://10.0.0.5`, `https://169.254.169.254`, `https://[::1]`, `https://[fd00:ec2::254]`, `https://100.64.0.1`, `https://x.test:8443` y un nombre que resuelve a 192.168.1.10, cuando se crean, entonces 400; dado un nombre que en el envío pasa a resolver a 10.0.0.1 (rebinding), entonces el intento queda `blocked_destination` y no se abre conexión.
- **R15.** Dado un receptor que responde 302 a `https://169.254.169.254/`, entonces el intento queda `redirect` y no hay segunda petición.
- **R19.** Dado un `operator`, cuando llama a cualquier ruta de esta SPEC, entonces 403.

**Fuera de alcance.** FE-89 (adaptador sobre la API pública, F5, DLT-004); FE-90 (datos abiertos, N4); planes de uso en el borde (condición de cambio de D-23); *webhooks* de avisos de comunicación (FE-28 los publica en la plataforma y el correo, no por *webhook*).

## 2. Diseño

### 2.1 Contratos (CERRADA)

#### A. `contracts/openapi/spazia-api.openapi.yaml` → parte de 1.11.0 (menor, aditiva)

Esquemas nuevos o ampliados (`components/schemas`):

| Esquema | Cambio exacto |
|---|---|
| `ApiClient` | Añade `space_ids` (`type: array`, `minItems: 1`, `maxItems: 50`, `uniqueItems: true`, `items: {type: string, format: uuid}`; no se añade a `required` por compatibilidad: el servidor responde 400 si falta al crear, R2), `created_at` (`date-time`, `readOnly`), `revoked_at` (`date-time` o `null`, `readOnly`). `quota_per_minute` gana `maximum: 600`. `name` gana `minLength: 1`, `maxLength: 80`. |
| `ApiClientUsage` (nuevo) | `type: object`, `required: [api_client_id, from, to, buckets]`; `api_client_id` uuid; `from`, `to` date-time; `buckets`: array de `{hour: date-time, requests: integer ≥ 0, throttled: integer ≥ 0}` (`required` los tres). |
| `WebhookEventType` (nuevo) | `type: string`, `enum: [alert.opened, alert.closed, report.ready, task_run.finished, node.status_changed, webhook.ping]`. |
| `Webhook` | `event_types.items` pasa a `$ref: WebhookEventType` y gana `uniqueItems: true`, `maxItems: 6`; añade `description` (`string`, `maxLength: 200`), `consecutive_failures` (`integer`, `readOnly`), `created_at` (`date-time`, `readOnly`), `last_delivery_at` (`date-time` o `null`, `readOnly`). `url` gana `maxLength: 2048`. `status: disabled` lo fija solo el servidor (R13); el `admin` alterna `active`/`paused`. |
| `WebhookDelivery` | Añade `next_attempt_at` (`date-time` o `null`), `last_error` (`enum: [timeout, connection, http_status, blocked_destination, redirect, tls]` o `null`), `created_at` (`date-time`), `redelivery_of` (uuid o `null`). |

Operaciones nuevas (todas `tags: [integration]`, `x-roles: [admin]`, errores `Problem` RFC 9457):

| Método y ruta | `operationId` | Cuerpo | Respuestas |
|---|---|---|---|
| `GET /api/v1/api-clients/{api_client_id}/usage` (consulta `from`, `to` date-time, ventana ≤ 7 días, por omisión últimas 24 h) | `getApiClientUsage` | — | 200 `ApiClientUsage`; 400; 401; 403 `Forbidden`; 404 |
| `DELETE /api/v1/spaces/{space_id}/webhooks/{webhook_id}` | `deleteWebhook` | — | 204; 400; 401; 403 `TotpRequired`; 404; 409 (entregas `pending` o `retrying`: primero pausar) |
| `POST /api/v1/spaces/{space_id}/webhooks/{webhook_id}/rotate-secret` | `rotateWebhookSecret` | — | 200 `WebhookCreated`; 400; 401; 403 `TotpRequired`; 404; 409 (`disabled`) |
| `POST /api/v1/spaces/{space_id}/webhooks/{webhook_id}/test` | `testWebhook` | — | 202 `WebhookDelivery`; 400; 401; 403; 404; 409 (no `active`); 429 (≤ 5 pruebas por *webhook* y hora, `Retry-After`) |
| `POST /api/v1/spaces/{space_id}/webhooks/{webhook_id}/deliveries/{webhook_delivery_id}/redeliver` | `redeliverWebhookDelivery` | — | 202 `WebhookDelivery`; 400; 401; 403; 404; 409 (estado `pending` o `retrying`, o *webhook* no `active`); 429 (≤ 20 reenvíos por *webhook* y hora) |

Operaciones existentes que cambian sin alterar su forma: `createApiClient`, `createWebhook` y `updateWebhook` declaran además 409 (nombre de cliente repetido; URL repetida en el mismo espacio) y 429; `listApiClients` y `listWebhooks` sin cambio; `x-sensitive: true` en `createApiClient`, `revokeApiClient`, `createWebhook`, `updateWebhook`, `deleteWebhook` y `rotateWebhookSecret`. La validación SSRF de R14 devuelve 400 con `errors[].field = url` y `code = destination_not_allowed`.

#### B. `contracts/openapi/public-api.openapi.yaml` → 1.1.0 (menor, aditiva)

- `components/headers` nuevos: `RateLimit-Limit` (integer ≥ 1, cuota por minuto), `RateLimit-Remaining` (integer ≥ 0), `RateLimit-Reset` (integer ≥ 0, segundos hasta renovar), `Cache-Control` (`const: no-store`).
- Cada respuesta 200 de las 7 operaciones referencia las cuatro cabeceras; `TooManyRequests` añade las tres `RateLimit-*` a la `Retry-After` existente.
- Cada operación declara 400, 401, 404 y 429; las que exigen `aggregates:read` (`/current`, `/series`, `/occupancy/series`) declaran además 403. Alcance por operación en `x-scopes`: `space:read` para `/spaces`, `/spaces/{id}`, `/availability`, `/events`; `aggregates:read` para `/current`, `/series` y `/occupancy/series` (DPR-054).
- `/spaces` lista solo los espacios de la clave (`space_ids`).
- `info.description` añade: la clave solo en `X-Api-Key`; en la consulta → 400 (R4); fuera de alcance → 404 (R6).
- Nuevo documento descriptivo de *webhooks* (`webhooks:` de OpenAPI 3.1) con una entrada `spaziaEvent` (`post`, cuerpo `application/cloudevents+json` con `$ref` a `webhook-event.v1`, cabeceras `Webhook-Id`, `Webhook-Timestamp`, `Webhook-Signature`; respuestas esperadas 2xx).

#### C. Esquema nuevo `contracts/schemas/webhook-event.v1.schema.json` (`$id: urn:spazia:schema:webhook-event:1`)

CloudEvents 1.0, modo estructurado. `required: [specversion, id, source, type, time, datacontenttype, subject, data]`, `additionalProperties: false`.
- `specversion`: `const "1.0"`. `id`: uuid (= `event_id`, clave de idempotencia). `source`: patrón `^/spazia/(dev|prod)/spaces/[0-9a-f-]{36}$`. `type`: `enum` [`pe.edu.pucp.spazia.alert.opened.v1`, `…alert.closed.v1`, `…report.ready.v1`, `…task_run.finished.v1`, `…node.status_changed.v1`, `…webhook.ping.v1`]. `time`: date-time UTC con `Z`. `datacontenttype`: `const application/json`. `subject`: string ≤ 80 (identificador opaco del recurso).
- `data` por tipo (`allOf` con `if/then`, `additionalProperties: false` en cada uno):
  - `alert.opened`/`alert.closed`: `{alert_id, space_id, rule_id, severity: low|medium|high, state, at}`.
  - `report.ready`: `{report_id, space_id, kind, period_start (date), period_end (date), format: pdf|xlsx|csv}` (sin enlace de descarga: se baja con sesión).
  - `task_run.finished`: `{task_run_id, scheduled_task_id, space_id, kind, status: succeeded|failed, scheduled_for, finished_at}`.
  - `node.status_changed`: `{space_id, node_label (alias visible, no el UUID), state: online|offline|maintenance|quarantined, at}`.
  - `webhook.ping`: `{webhook_id, at}`.
- Ejemplos: `contracts/examples/webhook-event/valid/{alert-opened,report-ready,task-run-finished,node-status,ping}.json`; `invalid/{specversion-0.3,data-with-email,unknown-type,source-without-space,extra-field}.json`.

Firma (normativa, también en la descripción del esquema): `Webhook-Id` = `webhook_delivery_id`; `Webhook-Timestamp` = segundos Unix; `Webhook-Signature` = `v1,` + base64(HMAC-SHA256(secreto, `Webhook-Timestamp` + "." + cuerpo exacto en UTF-8)). El receptor rechaza marcas con más de 300 s de desfase. `Content-Type: application/cloudevents+json; charset=utf-8`; `User-Agent: Spazia-Webhooks/1`.

#### D. AsyncAPI
Sin cambios.

#### E. Datos: `backend/src/main/resources/db/migration/integration/V202611281100__integration_f4.sql`

- `CREATE TABLE api_client_space (api_client_id uuid NOT NULL, space_id uuid NOT NULL, created_at timestamptz NOT NULL DEFAULT now(), CONSTRAINT pk_api_client_space PRIMARY KEY (api_client_id, space_id), CONSTRAINT fk_api_client_space_client FOREIGN KEY (api_client_id) REFERENCES api_client (api_client_id) ON DELETE CASCADE, CONSTRAINT fk_api_client_space_space FOREIGN KEY (space_id) REFERENCES space (space_id))`; índice `ix_api_client_space_space (space_id)`.
- `ALTER TABLE api_client`: `ADD CONSTRAINT ck_api_client_prefix CHECK (key_prefix ~ '^spz_[a-z0-9]{8}$')`, `ck_api_client_hash CHECK (octet_length(key_hash) = 32)`, `ck_api_client_name CHECK (char_length(name) BETWEEN 1 AND 80)`, `ck_api_client_quota_max CHECK (quota_per_minute <= 600)`, `ck_api_client_revoked CHECK ((status = 'revoked') = (revoked_at IS NOT NULL))`; `uq_api_client_name UNIQUE (name)`.
- `CREATE TABLE api_client_usage_hour (api_client_id uuid NOT NULL, hour timestamptz NOT NULL, requests integer NOT NULL DEFAULT 0, throttled integer NOT NULL DEFAULT 0, CONSTRAINT pk_api_client_usage_hour PRIMARY KEY (api_client_id, hour), CONSTRAINT fk_api_client_usage_hour_client FOREIGN KEY (api_client_id) REFERENCES api_client (api_client_id) ON DELETE CASCADE, CONSTRAINT ck_api_client_usage_hour_n CHECK (requests >= 0 AND throttled >= 0 AND throttled <= requests), CONSTRAINT ck_api_client_usage_hour_trunc CHECK (hour = date_trunc('hour', hour)))`. Retención 90 días [SUPUESTO] por la tarea `purge` existente.
- `ALTER TABLE webhook`: `ADD COLUMN description text`, `ADD COLUMN consecutive_failures integer NOT NULL DEFAULT 0`, `ADD COLUMN secret_version smallint NOT NULL DEFAULT 1`, `ADD COLUMN updated_at timestamptz NOT NULL DEFAULT now()`, `ADD COLUMN last_delivery_at timestamptz`; `ck_webhook_event_types CHECK (cardinality(event_types) BETWEEN 1 AND 6 AND event_types <@ ARRAY['alert.opened','alert.closed','report.ready','task_run.finished','node.status_changed','webhook.ping'])`; `ck_webhook_description CHECK (description IS NULL OR char_length(description) <= 200)`; `ck_webhook_url_len CHECK (char_length(url) <= 2048)`; `ck_webhook_failures CHECK (consecutive_failures >= 0)`; `uq_webhook_space_url UNIQUE (space_id, url)`; índice `ix_webhook_active_space (space_id) WHERE status = 'active'`.
- `ALTER TABLE webhook_delivery`: `ADD COLUMN last_error text`, `ADD COLUMN last_attempt_at timestamptz`, `ADD COLUMN redelivery_of uuid`; `ck_webhook_delivery_error CHECK (last_error IS NULL OR last_error IN ('timeout','connection','http_status','blocked_destination','redirect','tls'))`; `redelivery_of` sin clave foránea, para que la marca de reenvío sobreviva a la purga de la entrega original; se reemplaza `uq_webhook_delivery_event` por el índice único parcial `uq_webhook_delivery_event ON webhook_delivery (webhook_id, event_id) WHERE redelivery_of IS NULL` (el reenvío manual repite `event_id`, R18); índice `ix_webhook_delivery_webhook (webhook_id, created_at DESC)`.
- `CREATE TABLE webhook_delivery_attempt (webhook_delivery_id uuid NOT NULL, attempt smallint NOT NULL, attempted_at timestamptz NOT NULL, status_code smallint, error text, duration_ms integer NOT NULL, CONSTRAINT pk_webhook_delivery_attempt PRIMARY KEY (webhook_delivery_id, attempt), CONSTRAINT fk_webhook_delivery_attempt_delivery FOREIGN KEY (webhook_delivery_id) REFERENCES webhook_delivery (webhook_delivery_id) ON DELETE CASCADE, CONSTRAINT ck_webhook_delivery_attempt_n CHECK (attempt BETWEEN 1 AND 4), CONSTRAINT ck_webhook_delivery_attempt_error CHECK (error IS NULL OR error IN ('timeout','connection','http_status','blocked_destination','redirect','tls')), CONSTRAINT ck_webhook_delivery_attempt_outcome CHECK ((status_code BETWEEN 200 AND 299) = (error IS NULL)), CONSTRAINT ck_webhook_delivery_attempt_ms CHECK (duration_ms >= 0))`.
- `rate_bucket`: sin cambio en esta migración (el alcance `api_client` ya existe). El alcance nuevo `webhook_admin` (pruebas y reenvíos de *webhook*) se añade a `ck_rate_bucket_scope` en `shared/V202611281150__shared_f4.sql`, único dueño de ese `CHECK` en F4 (ver SPEC-024 §2.1 E).

Desvío (LOTE-F4-01, DPR-037, D-11): `webhook_delivery_attempt` (PK `space_id, webhook_delivery_id, attempt`), `api_client_usage_hour` (PK `api_client_id, space_id, hour`, FK a `api_client_space`) y `validation_session` (FK `space_id, campaign_id`) llevan `space_id NOT NULL` con FK compuesta al padre; la hora de `api_client_usage_hour` se valida con `AT TIME ZONE 'America/Lima'`.

#### F. Puertos y eventos Java (API publicada de los módulos, paquete raíz del módulo)

- Consumidos por `integration` (ya existen): `alerting.AlertChanged`, `reporting.ReportReady`, `devices.NodeStatusChanged`. Nuevo en LOTE-F4-01 (lo fija la parte A del lote): `scheduling.TaskRunFinished(UUID taskRunId, UUID scheduledTaskId, Optional<UUID> spaceId, String kind, String status, Instant scheduledFor, Instant finishedAt)`. Las ejecuciones globales (`spaceId` vacío) no generan *webhook*.
- `integration` no publica API para otros módulos. Interno (`integration/internal/**`, LOTE-F4-05): `ApiKeyAuthenticationFilter`, `PublicApiController`, `ApiClientService`, `WebhookService`, `WebhookOutboxListener` (`@ApplicationModuleListener`), `WebhookDispatcher` (sondeo por `FOR UPDATE SKIP LOCKED` cada 10 s sobre `ix_webhook_delivery_due`), `DestinationGuard` (R14, R15), `WebhookSigner`.
- Lecturas de la API pública: reutiliza `space.SpaceDirectory`, `telemetry.ReadingsView`, `shared.OccupancyView` y las consultas de `booking`; lo que falte se añade como archivo nuevo `<módulo>/query/Public*.java` sin tocar el resto del módulo.

#### G. Configuración (`application.yaml`, con valor por omisión)

`spazia.integration.webhook.timeout=10s`, `…backoff=60s,300s,1800s`, `…jitter=0.1`, `…max-attempts=4`, `…disable-after-dead=10`, `…poll-interval=10s`, `…signature-tolerance=300s`, `…secret-kek-parameter=/tesis-spazia/${spazia.env}/integration/webhook-kek` (SecureString, 32 B en base64; la crea la IaC con valor aleatorio, nunca pasa por el chat), `spazia.integration.public-api.default-quota-per-minute=60`.

#### H. IaC (LOTE-F4-01, `dev-infra`)
Parámetro `webhook-kek` (SecureString, `random_password` de 32 B, solo legible por el rol del núcleo); regla de tasa del filtro del borde para `/api/public/*` (300 peticiones por IP cada 5 min [SUPUESTO], D-13); comportamiento de caché `/api/public/*` sin caché (TTL 0) que reenvía `X-Api-Key`.

### 2.2 Módulos
`integration` depende de `space`, `telemetry`, `occupancy`, `booking`, `alerting`, `reporting`, `scheduling`, `devices`, `audit`, `identity` (solo `FeatureSwitches`) y `shared` solo por su API publicada; nadie depende de `integration`. `ModuleBoundariesTest` lo verifica.

### 2.3 Eventos
Consume los cuatro de 2.1 F. Mapeo: `AlertChanged.change = opened` → `alert.opened`; `closed` → `alert.closed`; los demás cambios de alerta no se envían. `NodeStatusChanged` con `spaceId` nulo no se envía.

### 2.4 Seguridad por rol y espacio
Solo `admin` (02 §3.2). Los *webhooks* cuelgan de la ruta del espacio (DLT-036): un *webhook* de otro espacio en la ruta → 404 (DLT-037 c). La clave de API no da acceso a `/api/v1/**` (el filtro de clave solo atiende `/api/public/**`; la sesión no atiende `/api/public/**`). Comparación del *hash* en tiempo constante. La clave y el secreto nunca entran en registros (`HopLog` los enmascara).

### 2.5 Observabilidad
Métricas `spazia_public_api_requests_total{status}`, `spazia_webhook_deliveries_total{outcome}`, `spazia_webhook_delivery_seconds`; registro por intento con `webhook_delivery_id`, estado y duración, sin cuerpo; auditoría de R20.

## 3. Tareas (LOTE-F4-05)

| # | Tarea | Cubre | Prueba clave |
|---|---|---|---|
| T1 | Clientes: crear (clave y *hash*), listar, revocar, alcance por espacio, uso por hora | R1, R2, R9, R19, R20 | `ApiClientServiceTest` (clave una vez; *hash* 32 B) |
| T2 | Filtro de clave, alcance y cuota con cabeceras `RateLimit-*` | R3–R7 | `PublicApiAuthIT` (matriz CP-23, dos réplicas simuladas) |
| T3 | Controlador de las 7 lecturas públicas con DTO agregados | R8 | `PublicApiContractIT` contra `public-api` 1.1.0 |
| T4 | Oyente de eventos → *outbox* idempotente | R10 | `WebhookOutboxListenerIT` (reentrega = 1 fila) |
| T5 | Despachador con firma, reintentos y desactivación | R11–R13 | `WebhookDispatcherIT` con receptor local y reloj inyectado |
| T6 | `DestinationGuard` (SSRF, sin redirecciones, IP fijada) | R14, R15 | `DestinationGuardTest` (tabla de destinos de R14) |
| T7 | Secreto cifrado, rotación, prueba, reenvío y borrado | R16–R18 | `WebhookAdminIT` |
| T8 | Vista `/admin/api` y cliente de ejemplo en `docs/examples/public-api-client/` (verifica firma y consume una lectura) | R1, R11 | E2E `admin` crea clave (una vez); prueba del ejemplo |

## 4. Verificación
- **Comandos.** `./mvnw -B -ntp verify` (incluye `ModularityTest`, `SkeletonProblemTest`); `python -X utf8 contracts/harness/run.py`; `node --experimental-strip-types --test tools/acceptance/contracts/*.spec.ts`; `npm run e2e`; en la nube (V2) el arnés de CP-23 y CP-12 del `qa`.
- **Resultado esperado.** Todo verde; arnés de contratos 0 hallazgos; CP-23 sin desviaciones de la matriz; CP-12 con firma válida, ≥ 3 reintentos, 0 duplicados en el receptor y 0 conexiones a destinos bloqueados.
- **Filas EV previstas.** CP-23 (matriz en `prod` por la CDN, incluida la regla del borde con `X-Forwarded-For` falsificado, PV-07 c); CP-12 (firma, reintentos, idempotencia y SSRF); PV-07 (j) para `/api/public/*` sin caché.
- **Capturas FIG previstas.** `/admin/api`: lista de clientes, diálogo de clave mostrada una vez, detalle de *webhook* con entregas; `admin`, 1440 px, claro y oscuro.

## 5. Antecedente en el prototipo
El MVP no tenía API pública ni *webhooks* (consultado por la skill `consulta-mvp` durante la planificación de F4: sin módulo equivalente). Nada que importar del *backend*; la vista se construye con los componentes del sistema de diseño.

## 6. Riesgos
- Rebinding de DNS: se mitiga fijando la IP validada en la conexión (R14); se prueba con un resolvedor inyectado.
- Pregunta abierta: FE-27 (absorbida) habla de «tareas»; se interpreta como ejecuciones de tareas programadas (`task_run.finished`). Si el tesista se refiere al tablero de tareas de operadores (FE-15, N4), se añade `work_item.status_changed` cuando ese módulo exista, como cambio aditivo al enum. [SUPUESTO]
- Cuota de borde de 300 por IP cada 5 min y retención del uso por hora de 90 días: [SUPUESTO], configurables.
- Cambiar `event_types.items` a un `enum` estrecha la entrada; no hay clientes del contrato en producción (la vista `/admin/api` está `built:false`), por lo que no rompe a nadie; si el comprobador de compatibilidad lo marca, se registra como excepción justificada en la PR del lote 01.
