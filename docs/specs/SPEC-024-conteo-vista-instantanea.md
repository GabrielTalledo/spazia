# SPEC-024 · Conteo configurable, validación, calidad y vista instantánea efímera

| Campo | Valor |
|---|---|
| **Fase** | F4 (contratos en LOTE-F4-01; conteo en LOTE-F4-05; vista instantánea en LOTE-F4-07; tareas de operaciones en LOTE-F4-05) |
| **Estado** | especificada (sección «Contratos» cerrada) |
| **FE** | FE-66, FE-67, FE-69, FE-70, FE-103; FE-18 (`maintenance_plan`) y respaldo lógico (`dump`) del catálogo SD-09 |
| **RF** | RF-28, RF-05, RF-21 (zonas versionadas) |
| **RNF** | RNF-14, RNF-12 |
| **D** | D-27, D-07, D-26, D-06 (retención), D-17 (respaldos) |
| **INV** | INV-07, INV-05, INV-06, INV-15 |
| **PV/CP** | CP-22 (ampliado), PV-07 (g), PV-14 (zonas y validación) |
| **SD** | SD-09 |
| **Deltas** | DLT-016, DLT-017, DLT-036, DLT-037 |
| **ADR** | ADR-0023; ADR-0024 (cierre de brechas, §7); ADR-0017 (respaldo lógico) |
| **Acciones** | DAT-06 (modelo y capacidad del nodo emulado, [SUPUESTO]) |

## 1. Requisitos

**Historias por rol.**
- Como `admin`, quiero dibujar las zonas sobre una imagen de configuración que solo vive en mi navegador y ajustar los parámetros de visión validados por el esquema del agente, para que el conteo sea correcto sin guardar imágenes.
- Como `operator`, quiero ver durante 60 s una imagen censurada del espacio, indicando el motivo, para verificar una ocupación o incidente sin acceder a video.
- Como `admin`, quiero campañas de validación con conteo manual y la calidad y deriva por nodo, para defender la exactitud del conteo con cifras.
- Como sistema, quiero generar las órdenes de trabajo del plan de mantenimiento y el respaldo lógico en su fecha.

**Requisitos (EARS).**
- **R1.** Cuando un `admin` publica zonas, el sistema debe crear una versión nueva inmutable de cada zona (polígono en píxeles de la imagen de 320 px), escribir `vision.zones_version` en la configuración del nodo y conservar las anteriores; un `operator` recibe 403 (DLT-017).
- **R2.** Cuando se escribe el bloque `vision` de la configuración, el sistema debe validarlo contra `vision-config.v1` y contra el esquema de parámetros que publica la versión del agente del nodo (`agent_params_schema` del informe de estado); un valor fuera de rango responde 422 con el puntero del campo.
- **R3.** Cuando un `operator` o `admin` pide una vista instantánea con `purpose = view` y un `reason` de la lista cerrada, el sistema debe: comprobar alcance, cuota y que el conteo del nodo esté operativo; abrir un cliente MQTT efímero (≤ 30 s); suscribirse solo a `tesis-spazia/{env}/v1/{node_id}/snapshots/{command_id}`; publicar `capture_snapshot`; devolver el JPEG en la respuesta HTTP con `Cache-Control: no-store`; cerrar el cliente.
- **R4.** Cuando la imagen no llega en 30 s, el sistema debe responder 504 y marcar la orden `expired`.
- **R5.** Cuando el conteo del nodo no está operativo (nodo no `online`, `vision.enabled = false` o última muestra con calidad `error` o más antigua que 2 ciclos), el sistema debe responder 409 sin publicar la orden.
- **R6.** Cuando un usuario supera 6 vistas por hora o 20 por día en un espacio, el sistema debe responder 429 con `Retry-After`; al cruzar la mitad de cualquiera de las dos cuotas, debe avisar una vez a los `admin` del espacio.
- **R7.** Cuando `purpose = config`, solo un `admin` puede pedirla (`capture_config_image`, solo `admin`); el resto recibe 403.
- **R8.** El nodo debe producir la imagen con ancho ≤ `max_width_px` (≤ 320), desenfoque global, bloques opacos sobre cada persona detectada y JPEG ≤ 100 KB publicado con QoS 0 y sin retención; si no puede censurar, responde con `error` y no envía imagen.
- **R9.** Ninguna imagen debe persistir en el núcleo, el depósito, la base, los registros ni el navegador (INV-07): el núcleo no la escribe a disco ni la registra; el navegador la muestra desde memoria como `blob:` revocado a los 60 s, sin descarga ni menú contextual, y la de configuración se descarta al salir del editor.
- **R10.** Cuando se pide una vista instantánea, el sistema debe auditar actor, espacio, nodo, propósito, motivo, resultado y bytes, sin la imagen.
- **R11.** Cuando un `admin` crea una campaña de validación, el sistema debe enviar `run_validation_capture` al nodo en cada sesión programada; el nodo devuelve solo conteos por zona (`validation-result.v1`), y el `admin` registra su conteo manual de la misma ventana; el sistema calcula por sesión el error absoluto medio, el error relativo y la cobertura, y por campaña su agregado.
- **R12.** Cuando una campaña tiene menos sesiones con conteo manual que las planificadas, el sistema debe mostrar la cobertura real y no extrapolar.
- **R13.** El sistema debe calcular por nodo y día la calidad del conteo (proporción de cada bandera `ok`, `low_confidence`, `degraded_light`, `skipped`, `fallback`, `error` y de huecos) y una señal de deriva: si la media móvil de 7 días de confianza baja más de 0,10 respecto de la referencia de los 7 días posteriores a la última activación del modelo, o si la proporción `ok` cae por debajo de 0,70 [SUPUESTO], publica `drift_suspected` (aviso al `admin`, una vez por nodo y episodio).
- **R14.** En toda serie, un valor nulo debe mostrarse como «sin dato», nunca como cero.
- **R15.** Cuando corre la tarea `maintenance_plan` (FE-18), el sistema debe crear una `work_item` por cada elemento del plan cuya fecha cae en la ejecución, con origen `task`, idempotente por `(task_run_id, plan_item)`.
- **R16.** Cuando corre la tarea `dump`, el sistema debe ejecutar `pg_dump -Fc` y subirlo al prefijo `daily/` (y a `weekly/` el día configurado) del depósito de respaldos según ADR-0017, registrando tamaño y SHA-256; al fallar, la ejecución termina `failed` y avisa al `admin`.

**Criterios de aceptación.**
- **R1.** Dado un `operator`, cuando hace `POST …/zones`, entonces 403; dado un `admin`, entonces 201 con `version = anterior + 1` y la configuración del nodo con el nuevo `zones_version`.
- **R2.** Dado `vision.every_s = 1` con el agente que publica mínimo 5, entonces 422 con `pointer = /vision/every_s`.
- **R3–R4 (CP-22 ampliado).** Dado el nodo emulado, cuando un `operator` pide la vista, entonces 200 `image/jpeg` ≤ 100 KB, ancho ≤ 320, `Cache-Control: no-store`; tras la prueba, 0 objetos nuevos en todos los depósitos, 0 filas con `bytea` o base64 de imagen en la base, 0 coincidencias de cabecera JPEG (`FFD8FF`) o `data:image` en los registros del núcleo y 0 entradas en el almacenamiento y la caché del navegador. Con el nodo silencioso, 504 en ≤ 31 s y la orden `expired`.
- **R5.** Dado `vision.enabled = false`, entonces 409 y 0 órdenes publicadas.
- **R6.** Dado un `operator` con 6 vistas en la última hora en A, entonces la séptima responde 429; la cuarta generó un aviso al `admin`.
- **R7.** Dado un `operator`, cuando pide `purpose = config`, entonces 403.
- **R8.** El emulador produce una imagen ≤ 100 KB con los bloques; la prueba unitaria del censurador comprueba que cada caja detectada queda opaca.
- **PV-07 (g).** Con las credenciales del cliente efímero, una suscripción a `tesis-spazia/prod/v1/+/telemetry` o a `…/snapshots/#` es rechazada; solo se admite el tópico exacto con un `command_id` concreto.
- **R11–R12.** Dada una campaña con 3 sesiones y 2 con conteo manual, entonces la campaña informa cobertura 2/3 y el error medio de 2 sesiones.
- **R13.** Dados 7 días con confianza media 0,15 por debajo de la referencia, entonces un `drift_suspected` y un aviso.
- **R15.** Dado un plan con 2 elementos con fecha hoy, cuando la tarea corre dos veces, entonces 2 `work_item`.
- **R16.** Dado el entorno local, cuando corre `dump`, entonces hay un objeto en `daily/` con su SHA-256 registrado y `pg_restore --list` lo lee.

**Fuera de alcance.** Video o secuencias (D-27); almacenamiento de imágenes de validación (no existen: el nodo solo cuenta); reentrenamiento (D-26); FE-71.

## 2. Diseño

### 2.1 Contratos (CERRADA)

#### A. Esquemas JSON nuevos
**`contracts/schemas/vision-config.v1.schema.json`** (`$id: urn:spazia:schema:vision-config:1`; referenciado por `node-config.v2#/properties/vision`, que pasa a `$ref` sin cambiar su forma válida):
`type: object`, `additionalProperties: false`, `required: [enabled, every_s, model, zones_version]`:
- `enabled`: boolean; `every_s`: integer 5..900; `model`: `^[a-z0-9_-]{1,40}@\d+\.\d+\.\d+$`; `zones_version`: integer ≥ 1;
- `min_confidence`: number 0.05..0.95 (por omisión 0.35); `nms_iou`: number 0.1..0.9 (0.45); `input_size`: `enum [320, 416, 640]` (320); `min_box_px`: integer 4..200 (12); `max_detections`: integer 1..300 (150); `light_min_lux_proxy`: number 0..255 (40); `smoothing_window`: integer 1..10 (3);
- `snapshot`: objeto `{blur_sigma: number 2..20 (8), box_padding_px: integer 0..32 (6), jpeg_quality: integer 30..85 (60)}`, `additionalProperties: false`.
- Los rangos son el techo del contrato; el agente publica en `state.v1` `agent_params_schema` (subconjunto con `minimum`/`maximum` por campo) y el núcleo aplica el más estricto.
- Ejemplos: `valid/{minimal,full}.json`; `invalid/{every-s-too-low,unknown-field,bad-model-ref,snapshot-quality-high}.json`.

**`contracts/schemas/validation-result.v1.schema.json`** (`$id: urn:spazia:schema:validation-result:1`):
`required: [v, command_id, node_id, session_id, window_start, window_end, zones_version, model, samples]`; `v: const 1`; `command_id`, `node_id`, `session_id`: uuid; `window_*`: date-time; `zones_version`: integer ≥ 1; `model`: como arriba; `samples`: array 1..720 de `{at: date-time, counts: objeto de zone_name (`^[a-z0-9_-]{1,40}$`) → integer 0..500, maxProperties 20; quality: enum [ok, low_confidence, degraded_light, skipped, fallback, error]; confidence: number 0..1 o null}`. `additionalProperties: false` en todos los niveles; ningún campo admite imagen ni base64 (`maxLength` 64 en toda cadena). Ejemplos: `valid/session-3-zones.json`; `invalid/{with-image-field,too-many-samples,count-negative}.json`.

#### B. Esquemas existentes (aditivos)
- `command.v1`: `run_validation_capture` exige `params: {session_id: uuid, duration_s: integer 60..3600, every_s: integer 5..60}`; `capture_snapshot` y `capture_config_image` mantienen `max_width_px` y ganan `reply_qos: const 0`.
- `state.v1`: añade opcional `agent_params_schema` (objeto JSON Schema, ≤ 8 KB) y `vision_operational` (boolean).
- `command-catalog.v1.json`: `capture_config_image.roles = [admin]` (DLT-017), `provisional: false`; `run_validation_capture.roles = [admin]`, `class = maintenance` (TTL 300 s, DLT-016), `provisional: false`.
- `event.v1`: nuevo `kind = drift_suspected` (lo emite el núcleo en la tabla de eventos de nodo, no el nodo; `data: {metric: enum [confidence, ok_ratio], baseline: number, current: number}`); `node_event` amplía su `CHECK` (§E).

#### C. AsyncAPI `node-messaging` → 1.1.0
- Canal nuevo `validationResult`: `tesis-spazia/{env}/v1/{node_id}/validation/{command_id}`, operación `send` del nodo, mensaje `validationResult` (`payload: validation-result.v1`, QoS 1, sin retención).
- Canal `snapshotResponse` (existente): se documenta `bindings.mqtt.qos: 0`, `retain: false`, `payload` binario `image/jpeg` ≤ 102400 B, y la respuesta de error `{v:1, command_id, error: enum [not_operational, censor_failed, camera_unavailable, too_large]}` en `application/json` en el mismo tópico.

#### D. `contracts/openapi/spazia-api.openapi.yaml` → parte de 1.11.0

Esquemas:

| Esquema | Cambio exacto |
|---|---|
| `Zone` | Añade `readOnly`: `created_at`, `created_by_name`. |
| `ZoneSetCreate` (nuevo) | `required: [zones, image_width_px]`; `zones`: array 1..20 de `{name: ^[a-z0-9_-]{1,40}$, polygon_px: [[int,int]] 3..32 puntos, active: boolean}`, nombres únicos; `image_width_px`: integer 160..320; `node_id`: uuid opcional (nodo donde se aplica). |
| `ZoneSet` (nuevo) | `required: [version, zones, created_at]`; `version` integer ≥ 1; `zones` array `Zone`. |
| `VisionConfig` (nuevo) | `$ref` externo a `vision-config.v1`. |
| `NodeConfig` (existente) | `vision` pasa a `VisionConfig`. |
| `SnapshotRequest` | Sin cambio de forma; descripción: `purpose = config` exige `admin` y `reason = zone_setup`; `purpose = view` exige `reason` ≠ `zone_setup`. |
| `SnapshotQuota` (nuevo) | `required: [hour_used, hour_limit, day_used, day_limit, resets_at]`; enteros ≥ 0; `resets_at` date-time. |
| `ValidationCampaignCreate` (nuevo) | `required: [node_id, name, sessions]`; `name` 1..80; `sessions` array 1..30 de `{starts_at: date-time, duration_s: 60..3600}`; `every_s` 5..60 (15). |
| `ValidationCampaign` (nuevo) | `campaign_id`, `space_id`, `node_id`, `name`, `state` (`enum [planned, running, completed, cancelled]`), `model_version`, `zones_version`, `sessions_planned`, `sessions_with_manual`, `coverage` (0..1), `mae` (number o null), `mape` (number o null), `created_at`; `sessions`: array `ValidationSession`. |
| `ValidationSession` (nuevo) | `session_id`, `starts_at`, `duration_s`, `state` (`enum [scheduled, sent, captured, failed, expired]`), `manual_counts` (objeto zona → entero o null), `auto_mean` (objeto zona → number o null), `mae` (number o null), `coverage` (0..1 o null). |
| `ManualCount` (nuevo) | `required: [counts]`; `counts`: objeto zona → integer 0..500, 1..20 propiedades; `observer_note` ≤ 300. |
| `CountQuality` (nuevo) | `node_id`, `day` (date), `samples`, `expected_samples`, `ratios` (`{ok, low_confidence, degraded_light, skipped, fallback, error, missing}` number 0..1), `mean_confidence` (number o null), `drift_suspected` (boolean). |
| `MaintenancePlanItem` (nuevo) | `plan_item_id` ro, `title` 1..120, `description` ≤ 1000, `asset` ≤ 120, `every_days` 1..366, `next_due` (date), `active`. |

Operaciones:

| Método y ruta | `operationId` | Roles | Cuerpo → respuesta | Errores |
|---|---|---|---|---|
| `POST /api/v1/spaces/{space_id}/zones` (existente) | `createZoneVersion` | **admin** (antes operator, admin; DLT-017) | `ZoneSetCreate` → 201 `ZoneSet` | 400, 401, 403, 404, 409 (nodo sin conteo), 422 |
| `GET /api/v1/spaces/{space_id}/zones/versions` | `listZoneVersions` | operator, admin | → 200 `{items: ZoneSet[]}` (cursor) | 400, 401, 403, 404 |
| `PUT /api/v1/nodes/{node_id}/config` (existente) | `setNodeConfig` | admin | añade 422 (validación de `vision`) | — |
| `POST /api/v1/nodes/{node_id}/snapshots` (existente) | `captureSnapshot` | admin | sin cambio | 400, 401, 403, 404, 409, 429, 504 |
| `POST /api/v1/spaces/{space_id}/nodes/{node_id}/snapshots` (existente) | `captureSpaceNodeSnapshot` | operator, admin (`purpose = config` → 403 a operator) | sin cambio | 400, 401, 403, 404, 409, 429, 504 |
| `GET /api/v1/spaces/{space_id}/snapshots/quota` | `getSnapshotQuota` | operator, admin | → 200 `SnapshotQuota` (del usuario actual) | 400, 401, 403, 404 |
| `GET /api/v1/spaces/{space_id}/validation-campaigns` | `listValidationCampaigns` | operator, admin | → 200 `{items: ValidationCampaign[]}` | 400, 401, 403, 404 |
| `POST /api/v1/spaces/{space_id}/validation-campaigns` | `createValidationCampaign` | admin | `ValidationCampaignCreate` → 201 `ValidationCampaign` | 400, 401, 403, 404, 409 (nodo sin conteo o campaña abierta), 429 |
| `GET /api/v1/spaces/{space_id}/validation-campaigns/{campaign_id}` | `getValidationCampaign` | operator, admin | → 200 `ValidationCampaign` | 400, 401, 403, 404 |
| `POST /api/v1/spaces/{space_id}/validation-campaigns/{campaign_id}/cancel` | `cancelValidationCampaign` | admin | → 200 | 400, 401, 403, 404, 409 |
| `PUT /api/v1/spaces/{space_id}/validation-campaigns/{campaign_id}/sessions/{session_id}/manual-count` | `setManualCount` | admin | `ManualCount` → 200 `ValidationSession` | 400, 401, 403, 404, 409 (sesión sin captura), 422 (zona desconocida) |
| `GET /api/v1/spaces/{space_id}/count-quality` | `getCountQuality` | operator, admin | `from`, `to` (date, ≤ 92 días), `node_id` opcional → 200 `{items: CountQuality[]}` | 400, 401, 403, 404 |
| `GET /api/v1/maintenance-plan` | `listMaintenancePlan` | admin | → 200 `{items: MaintenancePlanItem[]}` | 401, 403 |
| `POST /api/v1/maintenance-plan` | `createMaintenancePlanItem` | admin | `MaintenancePlanItem` → 201 | 400, 401, 403 |
| `PUT /api/v1/maintenance-plan/{plan_item_id}` | `updateMaintenancePlanItem` | admin | `MaintenancePlanItem` → 200 | 400, 401, 403, 404 |
| `DELETE /api/v1/maintenance-plan/{plan_item_id}` | `deleteMaintenancePlanItem` | admin | → 204 | 401, 403, 404 |
| `GET /api/v1/spaces/{space_id}/maintenance-plan` | `listSpaceMaintenancePlan` | operator, admin | → 200 `{items: MaintenancePlanItem[]}` | 401, 403, 404 |
| `POST/PUT/DELETE /api/v1/spaces/{space_id}/maintenance-plan[/{plan_item_id}]` | `createSpaceMaintenancePlanItem`, `updateSpaceMaintenancePlanItem`, `deleteSpaceMaintenancePlanItem` | operator, admin | como las globales | añade 404 por recurso de otro espacio (DLT-037 c) |

`MaintenancePlanItem` lleva `space_id` (uuid o null; null solo por la ruta global). `getOccupancySeries` (existente): descripción aclara que `null` es «sin dato» (R14); añade el campo opcional `quality` por punto (bandera dominante).

#### E. Datos (migraciones por módulo)
**`space/V202611281300__space_f4.sql`:** `ALTER TABLE zone ADD COLUMN created_by uuid REFERENCES app_user, ADD COLUMN created_at timestamptz NOT NULL DEFAULT now(), ADD COLUMN image_width_px smallint NOT NULL DEFAULT 320, ADD COLUMN zone_set_version integer`; relleno `zone_set_version = version`; `SET NOT NULL`; `ck_zone_image_width (image_width_px BETWEEN 160 AND 320)`; `ck_zone_polygon (jsonb_typeof(polygon_px) = 'array' AND jsonb_array_length(polygon_px) BETWEEN 3 AND 32)`; índice `ix_zone_set (space_id, zone_set_version)`. Las filas nunca se actualizan salvo `active` (regla de inmutabilidad en `ZoneRepository`).
Desvío: `ck_zone_polygon` no se crea (pruebas existentes insertan `polygon_px` como `[]`; se valida en la aplicación) y `zone_set_version` lleva `DEFAULT 1` tras el relleno con `version` (DPR-037).

**`devices/V202611281200__devices_f4.sql` (compartido con SPEC-023 §2.1 E):**
- `CREATE TABLE snapshot_request (snapshot_request_id uuid PK, command_id uuid NOT NULL REFERENCES command, space_id uuid NOT NULL REFERENCES space, node_id uuid NOT NULL REFERENCES node, requested_by uuid NOT NULL REFERENCES app_user, purpose text NOT NULL, reason text NOT NULL, outcome text NOT NULL DEFAULT 'pending', bytes integer, width_px smallint, requested_at timestamptz NOT NULL DEFAULT now(), finished_at timestamptz)`; `CHECK`: `purpose IN ('view','config')`, `reason IN ('verify_occupancy','verify_incident','maintenance','zone_setup')`, `(purpose = 'config') = (reason = 'zone_setup')`, `outcome IN ('pending','delivered','not_operational','timeout','censor_failed','error')`, `bytes IS NULL OR bytes BETWEEN 1 AND 102400`, `width_px IS NULL OR width_px BETWEEN 1 AND 320`; índice `ix_snapshot_request_quota (requested_by, space_id, requested_at DESC)`. **Sin columna de imagen** (INV-07; la prueba de esquema lo comprueba: ninguna columna `bytea` ni de texto > 1 KB en la tabla).
- `node_event`: se reemplaza su `CHECK` de `kind` añadiendo `'drift_suspected'`.
- `ALTER TABLE node ADD COLUMN agent_params_schema jsonb, ADD COLUMN vision_operational boolean`.

**`shared/V202611281150__shared_f4.sql`:** `rate_bucket.scope` añade `'snapshot_hour'`, `'snapshot_day'` y `'webhook_admin'` (SPEC-022); este archivo es el único dueño del `CHECK` en F4.

**`occupancy/V202611281310__occupancy_f4.sql`:**
- `CREATE TABLE validation_campaign (campaign_id uuid PK, space_id uuid NOT NULL REFERENCES space, node_id uuid NOT NULL REFERENCES node, name text NOT NULL, state text NOT NULL DEFAULT 'planned', model_version_id uuid REFERENCES model_version, zones_version integer NOT NULL, every_s smallint NOT NULL DEFAULT 15, created_by uuid NOT NULL REFERENCES app_user, created_at timestamptz NOT NULL DEFAULT now())`; `CHECK state IN ('planned','running','completed','cancelled')`, `every_s BETWEEN 5 AND 60`; `uq_validation_campaign_open UNIQUE (node_id) WHERE state IN ('planned','running')`.
- `CREATE TABLE validation_session (session_id uuid PK, campaign_id uuid NOT NULL REFERENCES validation_campaign ON DELETE CASCADE, starts_at timestamptz NOT NULL, duration_s integer NOT NULL, state text NOT NULL DEFAULT 'scheduled', command_id uuid REFERENCES command, auto_counts jsonb, manual_counts jsonb, mae numeric(8,3), mape numeric(8,4), coverage numeric(5,4), manual_by uuid REFERENCES app_user, manual_at timestamptz)`; `CHECK`: `duration_s BETWEEN 60 AND 3600`, `state IN ('scheduled','sent','captured','failed','expired')`, `(manual_counts IS NULL) = (manual_at IS NULL)`, `auto_counts IS NULL OR jsonb_typeof(auto_counts) = 'object'`, `octet_length(coalesce(auto_counts::text,'')) <= 65536`; índice `ix_validation_session_due (starts_at) WHERE state = 'scheduled'`. `auto_counts` guarda `{zone: {mean, samples, ok_ratio}}`, nunca muestras crudas con imagen.
- `CREATE TABLE count_quality_day (node_id uuid NOT NULL REFERENCES node, day date NOT NULL, space_id uuid NOT NULL REFERENCES space, samples integer NOT NULL, expected_samples integer NOT NULL, ok integer NOT NULL, low_confidence integer NOT NULL, degraded_light integer NOT NULL, skipped integer NOT NULL, fallback integer NOT NULL, error integer NOT NULL, mean_confidence numeric(4,3), drift_suspected boolean NOT NULL DEFAULT false, PRIMARY KEY (node_id, day))`; `CHECK` de no negatividad y `samples <= expected_samples * 2`.

**`operations/V202611281320__operations_f4.sql`:**
- `CREATE TABLE maintenance_plan_item (plan_item_id uuid PK, space_id uuid REFERENCES space, title text NOT NULL, description text, asset text, every_days smallint NOT NULL, next_due date NOT NULL, active boolean NOT NULL DEFAULT true, created_by uuid NOT NULL REFERENCES app_user, created_at timestamptz NOT NULL DEFAULT now())`; `CHECK every_days BETWEEN 1 AND 366`, `char_length(title) BETWEEN 1 AND 120`; `space_id` nulo = plan general (se añade a la lista cerrada de `data-model.md`).
- `ALTER TABLE work_item ADD COLUMN plan_item_id uuid REFERENCES maintenance_plan_item, ADD COLUMN task_run_id uuid`; `uq_work_item_plan_run UNIQUE (task_run_id, plan_item_id) WHERE plan_item_id IS NOT NULL`.
- `CREATE TABLE logical_dump (logical_dump_id uuid PK, task_run_id uuid NOT NULL, object_key text NOT NULL, prefix text NOT NULL, size_bytes bigint NOT NULL, sha256 text NOT NULL, started_at timestamptz NOT NULL, finished_at timestamptz NOT NULL)`; `CHECK prefix IN ('daily','weekly')`, `sha256 ~ '^[0-9a-f]{64}$'`, `size_bytes > 0`; `uq_logical_dump_key UNIQUE (object_key)`. `GET /api/v1/backups` (existente) añade estos objetos a su respuesta sin cambiar su forma.

#### F. Puertos y eventos Java (paquete raíz de cada módulo)
```java
// devices
public interface InstantView {
  Snapshot capture(UUID actorId, UUID spaceId, UUID nodeId, String purpose, String reason, int maxWidthPx);
  record Snapshot(byte[] jpeg, int widthPx) {}           // no se guarda; se escribe a la respuesta y se descarta
}
public interface CountingStatus {
  boolean isOperational(UUID nodeId);
}
public interface ValidationCommands {
  UUID sendValidationCapture(UUID nodeId, UUID sessionId, int durationS, int everyS);
}
public record ValidationResultReceived(UUID commandId, UUID nodeId, UUID sessionId, String payloadJson, Instant at) {}
// occupancy
public record DriftSuspected(UUID nodeId, UUID spaceId, String metric, double baseline, double current, Instant at) {}
// space
public interface ZoneCatalog {
  Optional<Integer> currentZonesVersion(UUID spaceId);
  List<ZoneView> zones(UUID spaceId, int version);
  record ZoneView(UUID zoneId, String name, int version, List<int[]> polygonPx, boolean active) {}
}
```
Excepciones del puerto `InstantView` (en `devices`): `SnapshotNotOperationalException` → 409, `SnapshotQuotaExceededException(Duration retryAfter)` → 429, `SnapshotTimeoutException` → 504. Internos: `devices/internal/snapshot/**` (`EphemeralMqttClient` con AWS CRT por WebSocket SigV4, `SnapshotQuota`, `SnapshotAudit`); `occupancy/internal/validation/**`, `occupancy/internal/quality/**` (`CountQualityJob` diario a las 02:30 hora de Lima, `DriftDetector`); `operations/internal/maintenance/MaintenancePlanHandler` (`TaskType.MAINTENANCE_PLAN`), `operations/internal/dump/LogicalDumpHandler` (`TaskType.DUMP`). `notification` consume `DriftSuspected` y el aviso de mitad de cuota (`devices.SnapshotQuotaHalfReached(UUID userId, UUID spaceId, String window, Instant at)`).

#### G. Política IoT y configuración
- Prefijo de cliente efímero: `tesis-spazia-<env>-snap-<uuid>`; política `tesis-spazia-<env>-snapshot-client` adjunta al rol de la instancia por la condición de SigV4: `iot:Connect` solo `client/tesis-spazia-<env>-snap-*`; `iot:Subscribe` solo `topicfilter/tesis-spazia/<env>/v1/*/snapshots/*` (sin `#` ni `+` admitidos en el filtro pedido: el núcleo suscribe al tópico exacto); `iot:Receive` solo `topic/tesis-spazia/<env>/v1/*/snapshots/*`; sin `iot:Publish` (la orden la publica `DeviceGateway`, como hoy). IaC en `infra/` (lote 01).
- `application.yaml`: `spazia.devices.snapshot.timeout=30s`, `…max-bytes=102400`, `…quota.per-hour=6`, `…quota.per-day=20`, `…client-prefix=tesis-spazia-${spazia.env}-snap-`; `spazia.occupancy.quality.ok-ratio-threshold=0.70` [SUPUESTO], `…drift.confidence-drop=0.10` [SUPUESTO]; `spazia.operations.dump.weekly-day=SUNDAY`, `…dump.bucket=${SPAZIA_BACKUP_BUCKET}`.
- Registro: filtro de `logback` que descarta todo evento con `byte[]` o cadena ≥ 4 KB en los paquetes `devices.internal.snapshot`.

#### H. Nodo (`edge/spazia_node/vision/**`, `edge/spazia_node/snapshot/**`)
`censor.py` (desenfoque gaussiano global + rectángulos opacos con `box_padding_px`), `snapshot.py` (orden → captura → censura → JPEG con calidad descendente hasta ≤ 100 KB, o `too_large`), `validation.py` (muestreo y publicación de `validation-result.v1`), `params_schema.py` (publica `agent_params_schema` en el estado). El emulador produce imágenes sintéticas con cajas conocidas (nunca personas reales).

### 2.2 Módulos
`devices` (vista instantánea, órdenes, estado operativo), `space` (zonas), `occupancy` (validación, calidad, deriva), `operations` (plan, respaldo lógico), `notification` (avisos), `audit`. `occupancy` → `devices` (`ValidationCommands`, `CountingStatus`), `devices` → `space` (`ZoneCatalog`, para `zones_version`). Sin ciclos.

### 2.3 Eventos
`ValidationResultReceived` (devices → occupancy), `DriftSuspected` (occupancy → notification), `SnapshotQuotaHalfReached` (devices → notification), `TaskRunFinished` (de SPEC-022) para `maintenance_plan` y `dump`.

### 2.4 Seguridad por rol y espacio
Vista: `operator` en sus espacios, `admin` en todos; `config`, zonas, `vision`, campañas, conteo manual y plan general: `admin` (DLT-017). 403 a espacio visible fuera de ámbito y 404 a espacio invisible o recurso hijo ajeno (DLT-037). `Cache-Control: no-store` en toda respuesta con imagen (INV-14). Cuotas de INV-15.

### 2.5 Observabilidad
Métricas `spazia_snapshot_requests_total{purpose,outcome}`, `spazia_snapshot_latency_seconds`, `spazia_count_quality_ok_ratio{node}`; auditoría R10; ningún registro contiene bytes de imagen.

## 3. Tareas

| # | Lote | Tarea | Cubre | Prueba clave |
|---|---|---|---|---|
| T1 | 05 | Zonas versionadas solo `admin`, `zones_version` en la configuración | R1 | `ZoneVersionIT`; 403 a `operator` |
| T2 | 05 | `vision-config.v1` + esquema del agente, 422 con puntero | R2 | `VisionConfigValidatorTest` |
| T3 | 05 | Campañas, sesiones, conteo manual, MAE y cobertura | R11, R12 | `ValidationCampaignIT` |
| T4 | 05 | Calidad diaria y deriva | R13, R14 | `DriftDetectorTest`; `CountQualityJobIT` |
| T5 | 05 | `maintenance_plan` y `dump` | R15, R16 | `MaintenancePlanHandlerIT`; `LogicalDumpHandlerIT` (Testcontainers + MinIO o doble de S3) |
| T6 | 07 | Cliente efímero, cuota, 409/429/504, auditoría | R3–R7, R10 | `InstantViewIT` con *broker* de prueba; `SnapshotQuotaTest` |
| T7 | 07 | Censura y captura en el nodo y el emulador | R8 | `edge/tests/test_censor.py`, `test_snapshot.py` |
| T8 | 07 | Interfaz: visor de 60 s sin descarga; editor de zonas en memoria | R9 | E2E con revisión de almacenamiento, caché y `blob:` revocado |
| T9 | 07 | CP-22 ampliado y PV-07 (g) | R9, INV-06, INV-07 | barrido de depósitos, base, registros y navegador |

## 4. Verificación
- **Comandos.** `./mvnw -B -ntp verify`; `python -m pytest -q` en `edge/`; `python -X utf8 contracts/harness/run.py`; `npm run e2e`; `node --experimental-strip-types --test tools/acceptance/contracts/*.spec.ts`.
- **Resultado esperado.** Verde; barrido de INV-07 con 0 hallazgos; 504 en ≤ 31 s.
- **Filas EV previstas.** CP-22 ampliado (local y nube con el nodo emulado); PV-07 (g) con la política real; PV-14 zonas y campaña de validación (emulador; nodo doméstico cuando exista, DAT-06 [SUPUESTO]); respaldo lógico restaurable.
- **Capturas FIG previstas.** Visor de vista instantánea con motivo y contador (operator, 390 y 1440 px); editor de zonas (admin, 1440 px); calidad y deriva por nodo; campaña de validación con su cobertura; claro y oscuro.

## 5. Antecedente en el prototipo
El MVP tenía captura de configuración con zonas, pero guardaba la imagen y no la censuraba (consultado en la planificación de F4). Se toma la lección: la imagen no debe tocar disco en ningún punto. El editor de polígonos del frontend del MVP puede importarse según DLT-021 y DLT-029 (registro en `frontend_importados.csv`). Nada del *backend* ni del nodo se copia.

## 6. Riesgos
- El cliente efímero por consulta puede tardar en conectar (SigV4 + TLS); se mide en LOTE-F4-07 y, si el p95 supera 5 s, se evalúa un grupo de clientes con vida ≤ 30 s (sin cambiar la frontera de INV-06).
- Umbrales de deriva y calidad: [SUPUESTO] hasta la campaña con el nodo doméstico.
- `dump` con el `pg_dump` del contenedor del núcleo: la versión debe coincidir con la de la base; se fija en la imagen del contenedor.
- Las cuotas por usuario y espacio dependen de `rate_bucket`; una carrera puede admitir una vista de más; se acepta (conteo atómico por `INSERT … ON CONFLICT`).

## 7. Cierre de brechas (LOTE-F4-07, ADR-0024)

Esta sección prevalece sobre §2 y §3 donde las contradiga. No cambia ningún requisito R1 a R16 ni ningún criterio; solo el CÓMO.

### 7.1 Correcciones de §2
- **§2.1 B.**
  - `state.v1` no existe. El estado reportado es `shadow-reported.v1`, que lleva `agent_params_schema_ref {version, sha256}` y `vision_operational`; no lleva el esquema completo.
  - El esquema completo se registra con la versión del agente (§7.3 P2).
  - R2 se lee así: «el esquema de parámetros registrado para la versión del agente que el nodo reporta».
- **§2.1 E.**
  - `count_quality_day` es por zona: PK `(space_id, zone_id, day)`, con `node_id` como columna. `CountQuality` sigue informándose por nodo y día, agregando sus zonas.
  - `node.agent_params_schema` y `node.vision_operational` son una caché. La escribe `devices` al leer lo reportado en el *Shadow*.
- **§2.1 F.**
  - El cliente efímero usa Eclipse Paho MQTT v5 sobre WSS, con la URL prefirmada por SigV4 (`http-auth-aws` del SDK v2). No usa AWS CRT.
  - Los paquetes internos son `devices/internal/instant/**` (no `snapshot/**`).
  - Los canales son `SnapshotChannel`: `MqttSnapshotChannel` para `dev` y `prod`, e `InMemorySnapshotChannel` solo para `local` y `test`.
- **§2.1 G.**
  - El identificador de cliente es `tesis-spazia-<env>-snap-<command_id>`.
  - El permiso no es una política IoT: con SigV4 IoT Core evalúa la política IAM del rol de la instancia, que da Allow `iot:Connect` en `client/tesis-spazia-<env>-snap-*`, `iot:Subscribe` en `topicfilter/tesis-spazia/<env>/v1/*/snapshots/*` e `iot:Receive` en `topic/…/snapshots/*`, más Deny de `iot:Subscribe` en `topicfilter/*#*` y `topicfilter/*+*`.
  - `aws_iot_policy.snapshot_viewer` (prefijo `snapview-`) se retira.
  - El filtro de registros se aplica a `devices.internal.instant`.
  - Propiedad nueva: `spazia.devices.snapshot.channel` (`memory` | `mqtt`); el núcleo no arranca con `prod` y `memory`.
- **§2.1 H.**
  - El código del nodo vive en `edge/spazia_node/{vision,capture}/**`, no en `snapshot/**`.
  - Los resultados de validación usan `validation.v1` (§7.2), no el tópico `validation/{command_id}`.
- **§2.2.** `space` define el puerto `ZoneTargets` y lo implementa `devices`. Así se mantiene la única dirección `devices → space`.

### 7.2 Contratos y datos añadidos (todos aditivos)

| Pieza | Cambio |
|---|---|
| `zone-set.v1` (nuevo, `urn:spazia:schema:zone-set:1`) | `state.desired` del *Shadow* con nombre `zones`: `{schema: "zone-set/1", zones_version ≥ 1, image_width_px 160..320, zones: 0..20 × {zone_id: uuid, name: ^[a-z0-9_-]{1,40}$, polygon_px: enteros 0..320, 6..64 elementos, en pares x,y}}`, solo zonas activas, `additionalProperties: false`; reportado `{zones_version}`. Peor caso ≤ 7 680 B (CALCULADO 7 499 B) |
| `validation.v1` (nuevo, `urn:spazia:schema:validation:1`) | `allOf` del sobre + `command_id`, `session_id`, `window_start`, `window_end`, `zones_version`, `model`, `part` y `parts` (1..12) y `samples` (1..60, ítems de `validation-result.v1`); `reason` ∈ {`on_demand`, `backfill`}; sin `node_id` (INV-06) |
| `occupancy.v1` | Cada conteo gana `confidence` opcional (0..1 o null; nulo sin detecciones o con `skipped` o `error`) |
| AsyncAPI `node-messaging` 1.2.0 | Canales `validationIngest` (`$aws/rules/{rule}/v1/{node_id}/validation`) y `zonesShadow{Update,Delta,GetAccepted}`; `validationResult` queda obsoleto |
| OpenAPI 1.12.0 | `AgentRelease` gana `params_schema` (opcional, ≤ 8 KB) y `params_schema_sha256` (solo lectura); `createValidationCampaign` da 409 también sin conjunto de zonas publicado (`code: zones_not_published`); `setNodeConfig` y `setSpaceNodeConfig` dan 409 `code: agent_params_schema_unavailable` (el patrón de `Problem.code` es `^[a-z][a-z0-9_]{2,63}$`). `ZoneSetCreate` no cambia: el núcleo responde 422 si una coordenada sale de 0..`image_width_px` |
| Migración `devices` | `agent_release.params_schema jsonb` y `params_schema_sha256 text`, con `CHECK` de hex de 64 y de ≤ 8192 B |
| Migración `occupancy` | `occupancy_count.confidence real` con `CHECK` 0..1; `validation_session_part (session_id, part, parts, samples, sums jsonb, received_at, PK (session_id, part))` |
| Infraestructura | `ingest_kinds` gana `validation`; la política del nodo gana el *Shadow* `zones` (≤ 2 048 caracteres); IAM del rol según §7.1; Mosquitto con oyente WebSocket en `infra/local/compose.yaml` |

### 7.3 Comportamiento
- **P1 (FE-66, R1).**
  1. `createZoneVersion` crea las filas de la versión y emite `ZoneSetPublished`.
  2. `devices` escribe el *Shadow* `zones` y luego `vision.zones_version`.
  3. El nodo persiste el último conjunto válido y cuenta con el de la versión pedida; mientras no llega, usa el anterior y declara su versión.
  4. Una sesión de validación con otro `zones_version` termina `failed`.
- **P2 (FE-67, R2).**
  1. Al registrar una versión del agente se guarda su esquema; el hash es el SHA-256 del JSON compacto con claves ordenadas.
  2. `setNodeConfig` resuelve la referencia reportada y valida con `AgentParamsCheck`: 422 con el puntero del campo.
  3. Si hay referencia y no se resuelve: 409, sin publicar.
  4. Sin referencia: solo `vision-config.v1`.
- **P3 (FE-69, FE-70, R11, R13).**
  1. El nodo envía la validación por la cola local, en partes de ≤ 60 muestras.
  2. En `devices`, `ValidationMessageHandler` exige que la orden sea un `run_validation_capture` de ese nodo y es idempotente por `msg_id`.
  3. `occupancy` acumula por `(session_id, part)` y pasa la sesión a `captured` cuando están todas las partes.
  4. `run_validation_capture` corre en segundo plano y no bloquea `capture_snapshot`; una segunda validación simultánea responde `busy`.
- **P4 (FE-103, R3).** Igual que §2.1 G, con el cliente y el permiso de §7.1.
- **Avisos (R6, R13, R16).** Los consume `notification/internal/CountingNotices.java`, después de que LOTE-F4-04 esté en `main`.

### 7.4 Tareas y pruebas añadidas

| # | Tarea | Cubre | Prueba clave |
|---|---|---|---|
| T10 | Contratos y migraciones de §7.2 | R1, R2, R11, R13 | `contracts/harness/run.py`; CP-01; peor caso de `zone-set.v1` |
| T11 | *Shadow* `zones` y `ZoneTargets` | R1 | `ZoneVersionIT`, `ZoneShadowIT` |
| T12 | Esquema del agente registrado y 422/409 | R2 | `NodeConfigAgentParamsIT` |
| T13 | Validación por la ingesta en partes | R11, R12 | `ValidationMessageHandlerIT`, `ValidationCampaignIT` |
| T14 | Confianza del conteo | R13, R14 | `CountQualityJobIT` |
| T15 | Canal Paho + SigV4 e IAM | R3, R4, PV-07 (g) | `IotWebSocketUrlSignerTest`, `MqttSnapshotChannelIT` (Mosquitto en contenedor) |
| T16 | Filtro de registros binarios | R9 | `SnapshotLogSweepIT` (0 coincidencias de `FFD8FF` y de `data:image`) |
| T17 | Avisos de deriva, mitad de cuota y fallo del respaldo | R6, R13, R16 | prueba de `CountingNotices` con el doble de correo |
| T18 | Nodo: *Shadow* `zones`, partes, `confidence` y emulador por MQTT local | R1, R8, R11 | `edge/tests/test_zones_shadow.py`, `test_capture*.py` |

### 7.5 Riesgos añadidos
- **Límite del *Shadow*.** El de 8 KB está [NO VERIFICADO] contra la cuota de la cuenta, y el margen del peor caso es de 693 B. Condición de cambio en ADR-0024 §6.
- **Política del nodo.** Está cerca de 2 048 caracteres; se mide con `tofu console`.
