# Modelo de datos

Esquema completo de la base relacional: las 35 entidades del diagrama ER de 03 D-04 y las 12 que añade SD-07, con sus columnas, claves, restricciones, índices, particiones, retención y dueño por módulo. La especificación que lo sostiene es [SPEC-001](../specs/SPEC-001-modelo-datos.md); la herramienta de migración está en [ADR-0002](../adr/ADR-0002-herramienta-de-migracion.md); la explicación pedagógica, en [docs/guide/database.md](../guide/database.md).

**Fuentes.** 03 §1 y §4 (D-04: capas, ER, AP-01 a AP-18, respaldos), 03 D-11 y D-18; SD-07; 02 RF-06, RNF-14, FE-61, FE-94; 03 §8 (datos personales, RS-04); DLT-007, DLT-008, DLT-015, DLT-016, DLT-019 y DLT-020 (aceptados). Lo que el diseño no fija va marcado [SUPUESTO] (paso N: origen, según «Método de las decisiones de detalle»); las cifras llevan MEDIDO, CALCULADO o ESTIMADO.

## 1. Convenciones del esquema

| Regla | Aplicación |
|---|---|
| Motor | PostgreSQL 18 en RDS, una base y un esquema `public` (D-04, D-11). Extensiones: `btree_gist` 1.8, `pg_partman` 5.4.3 (esquema `partman`) y `pg_cron` 1.6.7. Sin PostGIS. |
| Nombres | `snake_case` en singular e inglés (D-25); FK `<tabla>_id`; prefijos `pk_`, `fk_`, `uq_`, `ck_`, `ex_`, `ix_`, `brin_` (CONVENCIONES). |
| Claves primarias | `uuid` UUIDv7 generado por la aplicación (orden temporal, sin secuencia compartida). Excepciones: claves naturales de series (`reading_*`, `occupancy_*`, `indicator_day`, `space_state`), `variable_catalog.variable_id smallint` y `user_session.token_hash`. |
| Pertenencia al espacio | Toda tabla operativa con alcance de espacio lleva `space_id uuid NOT NULL`. La tabla padre declara `uq_<tabla>_space_id (space_id, <tabla>_id)` y la hija referencia el par: `FOREIGN KEY (space_id, x_id) REFERENCES x (space_id, x_id)` (D-11). Así una fila no puede apuntar a un objeto de otro espacio. |
| Estados y enumeraciones | `text NOT NULL` con `CHECK (col IN (...))`, no tipos `ENUM`: añadir un valor es una migración aditiva que reemplaza el CHECK (expandir y contraer, ADR-0002). |
| Tiempo | `timestamptz` siempre; `ts` es el instante de medición en UTC; `ingested_at`/`received_at` el de llegada. Rangos con `tstzrange` semiabierto `[)`. |
| Nulabilidad | `NOT NULL` por defecto (X-03). Un nulo solo se admite cuando significa «sin dato» (INV-03) o «todavía no ocurrió» (marcas de tiempo de transición), y cada caso figura en §6. |
| Referencias entre módulos | Una FK solo apunta a un módulo anterior en el orden de migración (§8). La referencia inversa es una columna `uuid` sin FK («referencia lógica»), validada por el servicio. `space` y `app_user` son raíces que cualquier módulo posterior puede referenciar. |
| Lógica en la base | Sin disparadores de negocio (D-11: el alta de un espacio copia la plantilla por servicio, en una transacción). Única excepción: el guardián de solo inserción de `audit_log` (§3.15, DLT-019). RLS queda activable más adelante; no hay entidad de organización. |
| Roles de base | `spazia_owner`: dueño de todos los objetos; lo usan solo las migraciones (credencial propia de la herramienta de migración, ADR-0002) y los trabajos de `pg_cron`/`pg_partman`. `spazia_app`: rol de la aplicación, sin DDL, sin `TRUNCATE`, `REFERENCES` ni `TRIGGER`; `SELECT, INSERT, UPDATE, DELETE` en tablas operativas y solo `SELECT, INSERT` en `audit_log` y `app_log`. Al no ser dueño, no puede `ALTER`, `DETACH` ni `DROP`. Insumo de LOTE-F0-04 (seguridad de base). |
| *Bootstrap* | Extensiones y roles se crean fuera de las migraciones con `backend/src/main/resources/db/bootstrap/bootstrap.sql`, idempotente y ejecutado por el usuario administrativo (local: `initdb` de la Compose; pruebas: el contenedor; RDS: la unidad `spazia-db-init` de la instancia, solo con base nueva o forzada, con el secreto administrado por RDS, ADR-0009), porque `CREATE EXTENSION` de `pg_partman` y `pg_cron` exige superusuario o `rds_superuser` y Flyway corre como `spazia_owner` (ADR-0002). Crea `btree_gist`, `pg_partman` (esquema `partman`), `pg_cron` solo si `cron.database_name` es la base actual, los roles con `LOGIN` y sus permisos. Las contraseñas las pone cada entorno desde su secreto. |
| Auxiliar temporal `spazia_schedule` | `V1_01` crea `spazia_schedule(job, cron, comando)`: agenda en `pg_cron` solo si existe el esquema `cron`; `V1_15` la elimina. Permite clonar la base plantilla en las pruebas (la base con `pg_cron` activo mantiene una sesión fija y bloquea `CREATE DATABASE ... TEMPLATE`, MEDIDO). Los trabajos solo existen en la base real. |
| Conexiones | Pool de 10 conexiones por réplica (DLT-008); `statement_timeout` de 5 s [SUPUESTO de C] (paso 2: documentación de PostgreSQL, parámetro `statement_timeout`; el valor es inicial); `NOTIFY` con carga de solo `{space_id, kind}` (< 8000 B). |

## 2. Diagrama entidad-relación

Tres vistas para que el diagrama sea legible; las relaciones replican las de 03 D-04 y añaden las de SD-07. Las columnas están en §3.

### 2.1 Espacio, dispositivos, telemetría y ocupación

```mermaid
erDiagram
    space ||--o{ zone : contains
    space ||--o{ space_variable : measures
    variable_catalog ||--o{ space_variable : selected_in
    space ||--o{ space_photo : shows
    space ||--o| space_weather_setting : configures
    space ||--o{ node_assignment : hosts
    node ||--o{ node_assignment : assigned_by
    model_version ||--o{ node : deployed_on
    model_version ||--o{ model_deployment : released_as
    node ||--o{ model_deployment : receives
    node ||--o{ command : receives
    node ||--o{ node_event : emits
    node ||--o{ node_heartbeat : reports
    space_variable ||--o{ reading_minute : has
    space_variable ||--o{ reading_hour : aggregates
    space_variable ||--o{ reading_day : aggregates
    space_variable ||--|| space_state : current
    zone ||--o{ occupancy_count : counted_in
    model_version ||--o{ occupancy_count : produced_by
    zone ||--o{ occupancy_hour : aggregates
    zone ||--o{ occupancy_day : aggregates
    space ||--o{ indicator_day : summarizes
```

### 2.2 Reservas, alertas, avisos, planificación, operación e integración

```mermaid
erDiagram
    space ||--|| booking_policy : governed_by
    space ||--o{ calendar_slot : schedules
    calendar_slot ||--o| reservation : is
    calendar_slot ||--o| closure : is
    calendar_slot ||--o| event : is
    app_user ||--o{ reservation : books
    space ||--o{ alert_rule : defines
    alert_rule ||--o{ alert : triggers
    space ||--o{ recipient_rule : routes
    alert ||--o{ notification : notifies
    recipient_rule ||--o{ notification : selects
    app_user ||--o{ notification : receives
    space ||--o{ notice : publishes
    space ||--o{ report : produces
    space ||--o{ scheduled_task : plans
    scheduled_task ||--o{ task_run : executes
    space ||--o{ webhook : exposes
    webhook ||--o{ webhook_delivery : sends
    space ||--o{ work_item : tracks
    alert ||--o{ work_item : originates
```

### 2.3 Identidad, asistente, auditoría y transversales

```mermaid
erDiagram
    app_user ||--o{ space_assignment : holds
    space ||--o{ space_assignment : grants
    app_user ||--o{ user_session : opens
    app_user ||--o| totp_factor : enrolls
    app_user ||--o{ api_client : owns
    app_user ||--o{ ai_conversation : starts
    ai_conversation ||--o{ ai_message : contains
    app_user ||--o{ ai_call : asks
    space ||--o{ ai_call : budgets
    app_user ||--o{ audit_log : acts
    rate_bucket {
        text scope PK
        text subject_key PK
    }
    app_log {
        timestamptz ts PK "partición diaria"
        uuid app_log_id PK
    }
```

## 3. Tablas por módulo

Formato de cada tabla: columna, tipo, nulo («—» es `NOT NULL`; «sí» admite nulo, justificado en §6) y regla. Las claves e índices van debajo; cada índice cita el patrón de acceso (AP-##) que lo justifica (§4).

### 3.1 Módulo `space`

#### `space`
Capa: catálogo. Alta por servicio copiando la plantilla del tipo en una transacción (D-11, FE-80, FE-81).

| Columna | Tipo | Nulo | Regla |
|---|---|---|---|
| space_id | uuid | — | PK |
| name | text | — | 1–80 caracteres |
| slug | text | — | `uq_space_slug`; ruta pública y QR (FE-41); opaco: 10 caracteres base32 de un generador criptográfico, sin derivar del nombre ni del id (SPEC-006 R6) |
| kind | text | — | `ck_space_kind`: `court`, `slab`, `park`, `pool`, `other` [SUPUESTO: lista de plantillas de FE-81] (pasos 1 y 2: 02 FE-81; `CHECK` de PostgreSQL) |
| capacity | integer | — | `ck_space_capacity` > 0 (DLT-007) |
| timezone | text | — | IANA, por defecto `America/Lima` |
| opening_hours | jsonb | — | horario semanal `{dow: [[hh:mm, hh:mm]]}` |
| color | text | — | `#RRGGBB` |
| description | text | sí | texto opcional para la ficha |
| boundary_geojson | jsonb | sí | polígono WGS84 GeoJSON (sin PostGIS); la geometría anterior queda en `audit_log` |
| boundary_version | integer | — | por defecto 0; sube 1 con cada cambio del polígono (DLT-035) |
| occupancy_low | numeric(3,2) | — | 0,40 por defecto |
| occupancy_high | numeric(3,2) | — | 0,80; `ck_space_occupancy` low < high |
| occupancy_hysteresis | numeric(3,2) | — | 0,05 |
| public_data_enabled | boolean | — | visible en la API pública (D-23) |
| status | text | — | `ck_space_status`: `draft`, `active`, `archived` |
| created_at, updated_at | timestamptz | — | |

#### `zone`
Zona de conteo versionada (FE-66, FE-104). Una nueva geometría es una fila nueva con `version + 1`; la anterior queda `active = false`.

| Columna | Tipo | Nulo | Regla |
|---|---|---|---|
| zone_id | uuid | — | PK |
| space_id | uuid | — | FK `space`; `uq_zone_space_id (space_id, zone_id)` |
| name | text | — | |
| version | integer | — | ≥ 1; `uq_zone_version (space_id, name, version)` |
| polygon_px | jsonb | — | polígono en píxeles de la imagen del nodo |
| active | boolean | — | |
| created_at | timestamptz | — | |

#### `variable_catalog`
Catálogo técnico de variables enchufables (FE-82); se carga con la semilla.

| Columna | Tipo | Nulo | Regla |
|---|---|---|---|
| variable_id | smallint | — | PK |
| code | text | — | `uq_variable_catalog_code` (`temperature`, `uv_index`, `occupancy`…) |
| unit | text | — | |
| valid_min, valid_max | real | — | rango válido; `ck_variable_catalog_range` min < max |
| precision | smallint | — | decimales a mostrar; el nombre coincide con un tipo de PostgreSQL pero es válido como columna (MEDIDO en PostgreSQL 18) |
| categories | jsonb | — | bandas con nombre y color |
| source | text | — | `ck_variable_catalog_source`: `sensor`, `camera`, `derived` |

#### `space_variable`
Variables activas por espacio. Las series referencian este par, de modo que nunca hay lecturas de una variable no habilitada.

| Columna | Tipo | Nulo | Regla |
|---|---|---|---|
| space_id | uuid | — | PK, FK `space` |
| variable_id | smallint | — | PK, FK `variable_catalog` |
| enabled | boolean | — | |
| thresholds | jsonb | — | umbrales propios o `{}` (hereda del catálogo) |
| created_at | timestamptz | — | |

#### `space_photo`
Metadatos de la galería (D-22); el archivo vive en S3 con miniatura y versión media.

| Columna | Tipo | Nulo | Regla |
|---|---|---|---|
| space_photo_id | uuid | — | PK |
| space_id | uuid | — | FK `space` |
| position | smallint | — | `uq_space_photo_position (space_id, position)` |
| object_key | text | — | clave del original |
| thumb_key, medium_key | text | sí | se llenan al terminar el procesamiento |
| content_type | text | — | `image/jpeg`, `image/png`, `image/webp` |
| width, height | integer | — | |
| size_bytes | integer | — | |
| alt_text | text | — | texto alternativo (RNF-18) |
| status | text | — | `ck_space_photo_status`: `processing`, `ready`, `failed` |
| created_at | timestamptz | — | |

#### `space_weather_setting`
Configuración opcional del pronóstico del tiempo por espacio (CAMBIO-019, `V202611302101`). Sin fila rige el valor por omisión que calcula el módulo.

| Columna | Tipo | Nulo | Regla |
|---|---|---|---|
| space_id | uuid | — | PK `pk_space_weather_setting`; FK `space` |
| enclosure | text | sí | `open`, `semi_open`, `closed` |
| enabled | boolean | — | pronóstico activado |
| show_rain, show_temperature | boolean | — | `true` por omisión |
| show_wind | boolean | — | `false` por omisión |
| rain_threshold_percent | smallint | — | 60 por omisión (10 a 100) |
| temperature_unit | text | — | `celsius` (omisión) o `fahrenheit` |
| wind_unit | text | — | `kmh` (omisión) o `ms` |
| latitude, longitude | double precision | sí | ambas o ninguna, con rango; `ck_space_weather_setting_position` |
| updated_by | uuid | — | quien guardó |
| updated_at | timestamptz | — | `now()` por omisión |

### 3.2 Módulo `devices`

#### `node`
| Columna | Tipo | Nulo | Regla |
|---|---|---|---|
| node_id | uuid | — | PK |
| thing_name | text | — | `uq_node_thing_name`; nombre en IoT Core (D-01); `ck_node_thing_name CHECK (thing_name = node_id::text)`: el *Thing*, el `clientid` y el segmento `{node_id}` del tópico y del *Shadow* son el mismo valor (INV-06, AUD-F0-21) |
| hardware_model | text | — | |
| has_camera | boolean | — | |
| is_emulated | boolean | — | rótulo «Nodo emulado» solo en la consola del administrador |
| display_name | varchar(80) | sí | nombre legible que asigna el administrador (SPEC-009 R1); sin índice; migración `V202611251400` |
| status | text | — | `ck_node_status`: `provisioned`, `active`, `maintenance`, `retired` |
| model_version_id | uuid | sí | FK `model_version`; modelo vigente (ER `deployed_on`); nulo si no tiene cámara |
| agent_version, config_version | text, integer | — | últimos informados |
| last_seen_at | timestamptz | sí | nulo hasta el primer latido |
| presence_event | text | sí | último evento de presencia de IoT Core (`ck_node_presence_event`: `connected`, `disconnected`); solo indicio, no cambia el estado de enlace (SPEC-006 R45) |
| presence_at | timestamptz | sí | instante de ese evento; monótono: un evento más antiguo no lo reemplaza |
| quarantine_state | text | sí | `ck_node_quarantine_state`: `quarantined` (más de 5 msg/s) o `cut` (100 msg/s durante 10 s, certificado desactivado); nulo = sin restricción (INV-15, DLT-028) |
| quarantined_at | timestamptz | sí | instante (`received_at`) en que entró en cuarentena |
| link_state | text | sí | `ck_node_link_state`: `online` u `offline`; nulo hasta el primer mensaje. El barrido de silencio (> 660 s sin `last_seen_at`) lo pasa a `offline` y el primer mensaje posterior a `online`, con una sola transición y un `NodeStatusChanged` por cambio (SPEC-006 R26 y R48); la presencia no lo cambia |
| created_at, updated_at | timestamptz | — | |

Las cuatro columnas de presencia y cuarentena las agrega la migración aditiva `V202611251200__devices_ingest_state.sql` (LOTE-F1-04); `link_state`, la `V202611251300__devices_link_state.sql` (LOTE-F1-06).

Índice: `ix_node_last_seen (last_seen_at) WHERE status = 'active'` (AP-25).

#### `node_assignment`
| Columna | Tipo | Nulo | Regla |
|---|---|---|---|
| node_assignment_id | uuid | — | PK |
| node_id | uuid | — | FK `node` |
| space_id | uuid | — | FK `space` |
| valid | tstzrange | — | `[desde, hasta)`; `upper` infinito = vigente; `ck_node_assignment_valid` no vacío |
| location_lat | numeric(9,6) | sí | ubicación del nodo; nulo = sin ubicar (DLT-035) |
| location_lon | numeric(9,6) | sí | ídem |
| created_at | timestamptz | — | |

Restricciones: `ck_node_assignment_location_pair` (ambas coordenadas nulas o ambas presentes), `ck_node_assignment_location_range` (lat −90..90, lon −180..180), `ex_node_assignment_node EXCLUDE USING gist (node_id WITH =, valid WITH &&)` y `ex_node_assignment_space EXCLUDE USING gist (space_id WITH =, valid WITH &&)`: un nodo en un solo espacio y un espacio con un solo nodo en cada instante (03 D-04). Índice: `ix_node_assignment_open (node_id) WHERE upper_inf(valid)` (AP-08).

#### `model_version`
Catálogo de artefactos del modelo de conteo (CFL-024).

| Columna | Tipo | Nulo | Regla |
|---|---|---|---|
| model_version_id | uuid | — | PK |
| name, version | text | — | `uq_model_version (name, version)` |
| artifact_key | text | — | clave en S3 |
| sha256 | text | — | 64 hex |
| input_size | smallint | — | |
| status | text | — | `ck_model_version_status`: `candidate`, `approved`, `retired` |
| created_at | timestamptz | — | |

#### `model_deployment`
Despliegues del modelo a cada nodo (CFL-024 unifica aquí el historial; FE-57).

| Columna | Tipo | Nulo | Regla |
|---|---|---|---|
| model_deployment_id | uuid | — | PK |
| model_version_id | uuid | — | FK `model_version` |
| node_id | uuid | — | FK `node` |
| status | text | — | `ck_model_deployment_status`: `pending`, `deploying`, `active`, `failed`, `rolled_back`, `superseded` |
| stage | smallint | — | etapa del despliegue por etapas (FE-57) |
| requested_at | timestamptz | — | |
| finished_at | timestamptz | sí | nulo mientras no termina |
| detail | text | sí | causa de falla |

Índices: `uq_model_deployment_active (node_id) WHERE status = 'active'`; `ix_model_deployment_node (node_id, requested_at DESC)` (AP-30).

#### `command`
Órdenes a nodos (D-07, SD-04, DLT-016). El estado solo avanza: `created → sent → received → executing → succeeded | failed`, y `expired` desde cualquier estado no final. `received` también se admite desde `created`: el acuse prueba la entrega aunque el núcleo aún no haya persistido `sent`.

| Columna | Tipo | Nulo | Regla |
|---|---|---|---|
| command_id | uuid | — | PK; mismo id en los hasta 3 reenvíos |
| node_id | uuid | — | FK `node` |
| space_id | uuid | sí | espacio del nodo al emitir; nulo para nodos sin asignar (solo `admin`) |
| kind | text | — | código del catálogo de órdenes (02 §8.3) |
| class | text | — | `ck_command_class`: `interactive` (vigencia 60 s), `maintenance` (300 s) |
| params | jsonb | — | |
| state | text | — | `ck_command_state`: `created`, `sent`, `received`, `executing`, `succeeded`, `failed`, `expired` |
| attempts | smallint | — | 0–3 reenvíos |
| origin_kind | text | — | `ck_command_origin`: `user`, `task` y, desde LOTE-F3-05 (`V202611261410__command_system_origin.sql`), `system` (alarma local por regla, FE-100) |
| origin_id | uuid | — | `app_user_id`, `scheduled_task_id` o `alert_id` (referencia lógica) |
| created_at | timestamptz | — | |
| expires_at | timestamptz | — | `created_at` + vigencia de la clase |
| sent_at, finished_at | timestamptz | sí | aún no ocurrido |
| result_code, result_detail | text | sí | del acuse final |

Vencimiento (03 D-07, tabla de estados: «se alcanza `expires_at` sin estado terminal»): el núcleo marca `expired` toda orden en `created`, `sent`, `received` o `executing` cuyo `expires_at` pasó. `executing` también vence: la vigencia de mantenimiento (300 s, DLT-016) cubre la ejecución, y una orden que no informa resultado en ese plazo se da por vencida. Un acuse terminal que llega después se guarda en `node_event` (y su código en `result_code`/`result_detail`), pero el estado sigue `expired`: los estados terminales no cambian. Que el nodo no ejecute una orden vencida (INV-08) lo comprueba el nodo al recibirla.

Índices: `ix_command_pending (node_id, created_at) WHERE state IN ('created','sent','received','executing')` (AP-16); `ix_command_expiry (expires_at) WHERE state IN ('created','sent','received','executing')` (AP-26: el mismo conjunto de estados no terminales); `uq_command_system_origin (origin_id, node_id, kind) WHERE origin_kind = 'system'` (AP-16b: idempotencia de la alarma local por episodio de alerta y nodo).

#### `node_event`
Registro de los mensajes `event` y `ack` del nodo; su unicidad hace idempotente el procesamiento de ambos (INV-02).

| Columna | Tipo | Nulo | Regla |
|---|---|---|---|
| node_event_id | uuid | — | PK |
| node_id | uuid | — | FK `node` |
| msg_id | uuid | — | `uq_node_event_node_msg UNIQUE (node_id, msg_id)` (INV-02) |
| message_type | text | — | `ck_node_event_type`: `event`, `ack` |
| kind | text | — | eventos: el mismo vocabulario que `code` de `event.v1`: `node_started`, `sensor_fault`, `camera_fault`, `queue_high`, `storage_low`, `temperature_high`, `throttling`, `time_unsynced`, `deploy_failed` (02 §8.3) y `threshold_crossed` (03 D-05: cruce de umbral con variable, valor, umbral y `ts`, que abre la alerta); acuses: el estado informado. `ck_node_event_kind` (CAMBIO-004): `(message_type = 'event' AND kind IN (los 10 valores anteriores)) OR (message_type = 'ack' AND kind IN ('received','executing','succeeded','failed','expired'))` |
| command_id | uuid | sí | solo en `ack` (`ck_node_event_ack`: `message_type = 'ack'` ⇔ no nulo) |
| payload | jsonb | — | cuerpo validado (CP-01) |
| sent_at, received_at | timestamptz | — | |
| ts_skewed | boolean | — | \|sent_at − received_at\| > 120 s |
| traceparent | text | sí | W3C Trace Context si viene en el sobre (DLT-020) |

Índice: `ix_node_event_node_ts (node_id, received_at DESC)` (AP-25: diagnóstico del nodo).

#### `node_heartbeat`
Particionada por mes en `ts` (D-18). Latido de 02 §8.3.

| Columna | Tipo | Nulo | Regla |
|---|---|---|---|
| node_id | uuid | — | PK (node_id, ts); FK `node` |
| ts | timestamptz | — | PK; clave de partición |
| msg_id | uuid | — | trazabilidad |
| uptime_s | integer | — | |
| cpu_pct, mem_pct, disk_pct | real | — | 0–100 |
| soc_temp_c | real | — | |
| throttled | boolean | — | |
| queue_depth | integer | — | |
| link_type | text | — | `ck_node_heartbeat_link`: `wifi`, `ethernet`, `cellular` |
| rssi_dbm | smallint | sí | sin RSSI en enlace cableado |
| agent_version | text | — | |
| config_version | integer | — | |
| model_version | text | sí | nulo sin cámara |
| inference_p95_ms | real | sí | nulo sin cámara |
| valid_capture_ratio | real | sí | nulo sin cámara |
| ingested_at | timestamptz | — | |

Índices: PK (AP-25: último latido por nodo); `brin_node_heartbeat_ts USING brin (ts)` (03 D-04 (d): BRIN en tablas de solo inserción; beneficio [POR MEDIR]).

### 3.3 Módulo `telemetry`

#### `reading_minute`
Particionada por mes en `ts` (D-18). Columnas de 03 D-04 más la marca de reloj (X-01).

| Columna | Tipo | Nulo | Regla |
|---|---|---|---|
| space_id | uuid | — | PK (space_id, variable_id, ts); FK (space_id, variable_id) → `space_variable` |
| variable_id | smallint | — | PK |
| ts | timestamptz | — | PK; minuto exacto; clave de partición |
| mean, min, max | real | sí | nulos solo si `n = 0` (`ck_reading_minute_n`): «sin dato», nunca 0 (INV-03) |
| n | smallint | — | muestras válidas, ≥ 0 |
| node_id | uuid | — | nodo emisor (referencia lógica) |
| msg_id | uuid | — | mensaje de origen |
| ts_skewed | boolean | — | \|sent_at − received_at\| > 120 s |
| ingested_at | timestamptz | — | |

Inserción idempotente (AP-06): `ON CONFLICT (space_id, variable_id, ts) DO UPDATE ... WHERE reading_minute.ts_skewed AND NOT excluded.ts_skewed`: un reenvío no duplica, y una fila desfasada nunca desplaza a la correcta pero sí es reemplazada por ella. 03 D-04 (c) escribe AP-06 con `DO NOTHING`; el `DO UPDATE` condicional es necesario para la regla de reloj (X-01, SD-07) y equivale a `DO NOTHING` cuando ninguna fila está marcada (delta propuesto, DLT-023). Índices: PK con poda de particiones (AP-03, AP-18); `brin_reading_minute_ingested USING brin (ingested_at)` (edad del dato, IND-23) [POR MEDIR].

#### `reading_hour`
Particionada por año en `hour` (03 D-04 (a): «borrado por partición anual»). Se recalcula desde el minuto solo si la inserción creó o reemplazó la fila (PD-16, DLT-008); INV-18: coincide con su recálculo.

| Columna | Tipo | Nulo | Regla |
|---|---|---|---|
| space_id, variable_id | uuid, smallint | — | PK; FK → `space_variable` |
| hour | timestamptz | — | PK; inicio de la hora |
| sum | double precision | — | |
| min, max, mean | real | sí | nulos solo si `n = 0` |
| n | integer | — | muestras válidas |
| computed_at | timestamptz | — | |

Índices: PK (AP-04, AP-07).

#### `reading_day`
Igual que `reading_hour` con `day date` (día civil en la zona horaria del espacio). PK (space_id, variable_id, day) (AP-05, AP-07).

| Columna | Tipo | Nulo | Regla |
|---|---|---|---|
| space_id, variable_id | uuid, smallint | — | PK; FK → `space_variable` |
| day | date | — | PK |
| sum | double precision | — | |
| min, max, mean | real | sí | nulos solo si `n = 0` |
| n | integer | — | |
| computed_at | timestamptz | — | |

#### `space_state`
Último valor por variable: 1 a N, una fila por variable (CFL-024). Monótono: `ON CONFLICT ... DO UPDATE ... WHERE excluded.ts > space_state.ts`.

| Columna | Tipo | Nulo | Regla |
|---|---|---|---|
| space_id, variable_id | uuid, smallint | — | PK; FK → `space_variable` |
| value | real | sí | nulo = «sin dato» (INV-03) |
| category | text | sí | banda del catálogo; nula si `value` es nulo |
| ts | timestamptz | — | instante del valor |
| updated_at | timestamptz | — | |

Índices: PK (AP-01, AP-02 con `space_id = ANY($1)`).

### 3.4 Módulo `occupancy`

#### `occupancy_count`
Particionada por mes en `ts` (D-18). Mensaje de conteo de 02 §8.5.

| Columna | Tipo | Nulo | Regla |
|---|---|---|---|
| space_id | uuid | — | PK (space_id, zone_id, ts); FK (space_id, zone_id) → `zone` |
| zone_id | uuid | — | PK |
| ts | timestamptz | — | PK; clave de partición |
| count | smallint | sí | nulo = «sin dato», nunca 0 (INV-03) |
| count_low, count_high | smallint | sí | intervalo; nulos si `count` es nulo |
| quality | text | — | `ck_occupancy_count_quality`: `ok`, `low_confidence`, `degraded_light`, `skipped`, `fallback`, `error` |
| skip_reason | text | sí | solo con `skipped` o `error` (`ck_occupancy_count_null`: `count IS NULL` ⇔ calidad `skipped` o `error`) |
| model_version_id | uuid | sí | FK `model_version`; nulo en `fallback` sin modelo |
| config_version | integer | — | |
| zone_version | integer | — | versión del polígono usado |
| node_id, msg_id | uuid | — | origen |
| ts_skewed | boolean | — | misma regla que `reading_minute` |
| ingested_at | timestamptz | — | |
| confidence | real | sí | media de las puntuaciones aceptadas (ADR-0024 P3, R13); `ck_occupancy_count_confidence` 0..1; nula = «sin dato», nunca 0 (INV-03); migración `V202611281710` |
| level | text | sí | nivel de ocupación con histéresis (RF-14, R23): `ck_occupancy_count_level` admite `low`, `medium`, `high` y exige `count` no nulo; nulo si el conteo es nulo y en filas previas a la migración `V202611251210`. Lo calcula la ingesta sobre `count / space.capacity` con `space.occupancy_low/high/hysteresis`, partiendo del nivel anterior de la zona |

Índices: PK (AP-06 idempotente, AP-18 unión por PK).

#### `occupancy_hour`
Particionada por año en `hour` (03 D-04 (a)).

| Columna | Tipo | Nulo | Regla |
|---|---|---|---|
| space_id, zone_id | uuid | — | PK; FK → `zone` |
| hour | timestamptz | — | PK |
| mean | real | sí | nulo si `n_valid = 0` |
| max | smallint | sí | ídem |
| n_valid, n_expected | smallint | — | completitud (IND-22) |
| computed_at | timestamptz | — | |

Índices: PK (AP-27).

#### `occupancy_day`
| Columna | Tipo | Nulo | Regla |
|---|---|---|---|
| space_id, zone_id | uuid | — | PK; FK → `zone` |
| day | date | — | PK |
| mean, max | real, smallint | sí | nulos si `n_valid = 0` |
| peak_hour | smallint | sí | hora local del máximo (IND-09) |
| n_valid, n_expected | integer | — | |
| computed_at | timestamptz | — | |

Índices: PK (AP-27).

### 3.5 Módulo `booking`

#### `booking_policy`
Una fila por espacio (1 a 1).

| Columna | Tipo | Nulo | Regla |
|---|---|---|---|
| space_id | uuid | — | PK, FK `space` |
| slot_minutes | smallint | — | granularidad |
| min_minutes, max_minutes | smallint | — | `ck_booking_policy_duration` |
| max_advance_days | smallint | — | |
| max_active_per_user | smallint | — | |
| cancel_deadline_minutes | smallint | — | |
| no_show_release_minutes | smallint | — | liberación sin sanción (FE-06) |
| waitlist_enabled | boolean | — | FE-05 |
| updated_at | timestamptz | — | |

#### `calendar_slot`
Franja única para reservas, cierres y eventos: un cierre no puede cruzarse con una reserva (antecedente del prototipo).

| Columna | Tipo | Nulo | Regla |
|---|---|---|---|
| calendar_slot_id | uuid | — | PK; `uq_calendar_slot_space_id (space_id, calendar_slot_id)` |
| space_id | uuid | — | FK `space` (NOT NULL: X-03) |
| slot | tstzrange | — | `[inicio, fin)`; `ck_calendar_slot_slot` no vacío y finito |
| kind | text | — | `ck_calendar_slot_kind`: `reservation`, `closure`, `event` |
| status | text | — | `ck_calendar_slot_status`: `active`, `cancelled`, `released` (CHECK: X-03) |
| created_at, updated_at | timestamptz | — | |

Restricción: `ex_calendar_slot_overlap EXCLUDE USING gist (space_id WITH =, slot WITH &&) WHERE (status = 'active')` (AP-11). Índice GiST de la propia restricción para consultas de disponibilidad (AP-12). Un conflicto se responde 409; un interbloqueo se reintenta.

#### `reservation`
| Columna | Tipo | Nulo | Regla |
|---|---|---|---|
| reservation_id | uuid | — | PK |
| space_id | uuid | — | |
| calendar_slot_id | uuid | — | `uq_reservation_slot`; FK (space_id, calendar_slot_id) → `calendar_slot` |
| app_user_id | uuid | — | FK `app_user` |
| status | text | — | `ck_reservation_status`: `confirmed`, `cancelled`, `no_show`, `released`, `completed` [SUPUESTO de estados] (pasos 1 y 2: flujo de reservas y 02 FE-22; `CHECK` de PostgreSQL) |
| starts_at, ends_at | timestamptz | — | copia de `slot` para AP-13 |
| party_size | smallint | — | ≥ 1 |
| checked_in_at | timestamptz | sí | aún no ocurrido |
| cancelled_at | timestamptz | sí | aún no ocurrido |
| created_at | timestamptz | — | |

Índices: `ix_reservation_user (app_user_id, status, starts_at DESC)` (AP-13); `ix_reservation_space_start (space_id, starts_at)` (estadísticas y exportación de reservas por espacio, SPEC-015). Cancelar cambia `reservation.status` y `calendar_slot.status` en la misma transacción.

#### `closure`
| Columna | Tipo | Nulo | Regla |
|---|---|---|---|
| closure_id | uuid | — | PK; `uq_closure_space_id (space_id, closure_id)` |
| space_id | uuid | — | |
| calendar_slot_id | uuid | — | `uq_closure_slot`; FK (space_id, calendar_slot_id) → `calendar_slot` |
| reason | text | — | `ck_closure_reason`: `maintenance`, `environmental`, `administrative` (IND-16) |
| description | text | — | |
| notify_affected | boolean | — | difusión a afectados (FE-32) |
| created_at | timestamptz | — | |

#### `event`
| Columna | Tipo | Nulo | Regla |
|---|---|---|---|
| event_id | uuid | — | PK |
| space_id | uuid | — | |
| calendar_slot_id | uuid | — | `uq_event_slot`; FK (space_id, calendar_slot_id) → `calendar_slot` |
| title | text | — | |
| description | text | — | |
| is_public | boolean | — | |
| created_at | timestamptz | — | |

### 3.6 Módulo `alerting`

#### `alert_rule`
| Columna | Tipo | Nulo | Regla |
|---|---|---|---|
| alert_rule_id | uuid | — | PK; `uq_alert_rule_space_id (space_id, alert_rule_id)` |
| space_id | uuid | — | FK `space` |
| source | text | — | `ck_alert_rule_source`: `variable`, `node_silence` |
| variable_id | smallint | sí | solo con `variable`; FK (space_id, variable_id) → `space_variable` |
| operator | text | — | `ck_alert_rule_operator`: `above`, `below`, `outside` |
| threshold_low, threshold_high | real | sí | según `operator` (`ck_alert_rule_threshold`) |
| hold_seconds | integer | — | persistencia antes de abrir (660 s en silencio de nodo) |
| hysteresis | real | — | |
| severity | text | — | `ck_alert_rule_severity`: `low`, `medium`, `high` |
| escalation_minutes | smallint | — | 30 por defecto, 5–120 (DLT-015) |
| occupancy_ratio | real | sí | condición combinada con ocupación (F-02, DLT-007): nulo = regla solo ambiental; `ck_alert_rule_occupancy` (0 < r ≤ 1) |
| local_alarm | text | — | alarma local del nodo al abrirse la alerta (FE-100): `ck_alert_rule_local_alarm` `none` (por defecto), `display`, `display_sound`; desde LOTE-F3-05 (`V202611261420__alert_rule_local_alarm.sql`, contrato 1.7.0) |
| response_steps | text | sí | procedimiento de respuesta, 1 a 600 caracteres; `ck_alert_rule_response_steps` (CAMBIO-019, `V202611302100`) |
| consequence | text | sí | qué ocurre si no se atiende, 1 a 200 caracteres; `ck_alert_rule_consequence` (`V202611302100`) |
| enabled | boolean | — | |
| created_at, updated_at | timestamptz | — | |

Índice: `ix_alert_rule_enabled (space_id) WHERE enabled` (evaluación periódica de las reglas habilitadas de cada espacio, una consulta por espacio y tick; SPEC-012).

#### `alert`
Estados de RF-12: `open → acknowledged → closing → closed`, con silencio y escalamiento (FE-44).

| Columna | Tipo | Nulo | Regla |
|---|---|---|---|
| alert_id | uuid | — | PK; `uq_alert_space_id (space_id, alert_id)` |
| space_id | uuid | — | |
| alert_rule_id | uuid | — | FK (space_id, alert_rule_id) → `alert_rule` |
| state | text | — | `ck_alert_state`: `open`, `acknowledged`, `closing`, `closed` |
| severity | text | — | copia de la regla al abrir |
| opened_at | timestamptz | — | |
| trigger_value | real | sí | nulo en `node_silence` |
| acknowledged_at, acknowledged_by | timestamptz, uuid | sí | aún no ocurrido |
| closing_since, closed_at | timestamptz | sí | aún no ocurrido |
| silenced_until | timestamptz | sí | sin silencio; la severidad alta nunca se silencia (`ck_alert_silence`, DLT-015) |
| escalated_at | timestamptz | sí | aún no ocurrido |
| updated_at | timestamptz | — | |

Índices: `ix_alert_active (space_id, opened_at DESC, alert_id) WHERE state <> 'closed'` (AP-09, cursor `(opened_at, alert_id)`); `uq_alert_open_rule (space_id, alert_rule_id) WHERE state <> 'closed'` (AP-10: una alerta abierta por regla); `ix_alert_space_opened (space_id, opened_at)` (indicadores y exportación de alertas por espacio, abiertas y cerradas, SPEC-015).

#### `recipient_rule`
| Columna | Tipo | Nulo | Regla |
|---|---|---|---|
| recipient_rule_id | uuid | — | PK; `uq_recipient_rule_space_id (space_id, recipient_rule_id)` |
| space_id | uuid | — | FK `space` |
| stage | text | — | `ck_recipient_rule_stage`: `initial` (al abrir) o `escalation` (al vencer `escalation_minutes` sin reconocimiento, DLT-015) |
| min_severity | text | — | `ck_recipient_rule_severity`: `low`, `medium`, `high` |
| target_role | text | — | `ck_recipient_rule_role`: `operator`, `admin` |
| channel | text | — | `ck_recipient_rule_channel`: `platform`, `email` |
| quiet_start, quiet_end | time | — | 22:00 y 07:00 por defecto (DLT-015) |
| enabled | boolean | — | |
| created_at | timestamptz | — | |

### 3.7 Módulo `notification`

#### `notification`
Cola de salida (*outbox*, INV-10). `recipient_id` es un `app_user` (CFL-024 resuelto, [SUPUESTO de C]) (paso 1: `CONFLICTOS.md` CFL-024); `recipient_rule_id` indica la regla que lo eligió.

| Columna | Tipo | Nulo | Regla |
|---|---|---|---|
| notification_id | uuid | — | PK |
| space_id | uuid | — | FK `space` |
| source_kind | text | — | `ck_notification_source`: `alert`, `notice`, `reservation`, `system` |
| source_id | uuid | — | id del origen |
| alert_id | uuid | sí | FK (space_id, alert_id) → `alert`; no nulo ⇔ `source_kind = 'alert'` |
| recipient_id | uuid | — | FK `app_user` |
| recipient_rule_id | uuid | sí | FK (space_id, recipient_rule_id) → `recipient_rule` (D-11); nulo si el envío es directo |
| stage | text | — | `ck_notification_stage`: `initial`, `escalation` (copia de la regla) |
| channel | text | — | `ck_notification_channel`: `platform`, `email` |
| state | text | — | `ck_notification_state`: `pending`, `pending_budget`, `sending`, `sent`, `failed`, `cancelled` (DLT-015) |
| attempts | smallint | — | 0–3 reintentos exponenciales |
| next_attempt_at | timestamptz | — | |
| template_code | text | — | |
| payload | jsonb | — | variables del mensaje |
| sent_at, read_at | timestamptz | sí | aún no ocurrido |
| last_error | text | sí | |
| created_at | timestamptz | — | |

Unicidad: `uq_notification_dedup (source_kind, source_id, recipient_id, channel)`, que incluye `UNIQUE (alert_id, recipient_id, channel)` de 03 D-04 (c) cuando el origen es una alerta.

Escalamiento frente a la unicidad: una alerta notifica a cada destinatario como máximo una vez por canal, y no hace falta más, porque la alerta sigue visible en la plataforma mientras no se cierre (INV-10). El escalamiento (DLT-015) aplica las reglas `stage = 'escalation'`: llega a destinatarios nuevos (por ejemplo, `admin`) o a los mismos por un canal que aún no usaron (correo tras la plataforma); un par (destinatario, canal) ya notificado se omite sin error (`ON CONFLICT DO NOTHING`). Si una alerta se cierra y la condición vuelve, se abre otra alerta con otro `alert_id` y sus notificaciones son nuevas.

Índices: `ix_notification_due (next_attempt_at) WHERE state IN ('pending','pending_budget')` (AP-23); `ix_notification_recipient (recipient_id, created_at DESC)` (AP-23: bandeja de la plataforma y exportación ARCO de todos los canales).

#### `notice`
Avisos publicados (FE-99, FE-32).

| Columna | Tipo | Nulo | Regla |
|---|---|---|---|
| notice_id | uuid | — | PK |
| space_id | uuid | — | FK `space` |
| kind | text | — | `ck_notice_kind`: `info`, `closure`, `maintenance`, `event` |
| title, body | text | — | |
| closure_id | uuid | sí | FK (space_id, closure_id) → `closure` (D-11) cuando difunde un cierre |
| status | text | — | `ck_notice_status`: `draft`, `published`, `archived` |
| published_at, expires_at | timestamptz | sí | sin publicar / sin vencimiento |
| created_at | timestamptz | — | |

Índice: `ix_notice_published (space_id, published_at DESC) WHERE status = 'published'` (AP-30).

### 3.8 Módulo `scheduling`

#### `scheduled_task`
| Columna | Tipo | Nulo | Regla |
|---|---|---|---|
| scheduled_task_id | uuid | — | PK |
| scope | text | — | `ck_scheduled_task_scope`: `space`, `global` |
| space_id | uuid | sí | FK `space`; no nulo ⇔ `scope = 'space'` |
| kind | text | — | `ck_scheduled_task_kind`: `report`, `bulletin`, `notice`, `command`, `maintenance_plan`, `purge`, `dump`, `recalc`, `cert_expiry` (DLT-017) |
| cron_expr | text | — | |
| timezone | text | — | |
| params | jsonb | — | |
| enabled | boolean | — | |
| next_run_at | timestamptz | — | |
| last_run_at | timestamptz | sí | nunca ejecutada |
| created_by | uuid | sí | FK `app_user`; nulo solo en las tareas de plataforma que siembra una migración (sin autor) |
| created_at, updated_at | timestamptz | — | |

Semilla: `V202611281500__scheduling_daily_ops_task` crea, si no existe, la tarea global `daily_ops_report` con `0 6 * * *` en America/Lima (SPEC-021 R15) y `created_by` nulo.

Índice: `ix_scheduled_task_due (next_run_at) WHERE enabled` (AP-14: lote de 10 cada 30 s con `FOR UPDATE SKIP LOCKED`).

#### `task_run`
| Columna | Tipo | Nulo | Regla |
|---|---|---|---|
| task_run_id | uuid | — | PK |
| scheduled_task_id | uuid | — | FK `scheduled_task` |
| scheduled_for | timestamptz | — | `uq_task_run_window (scheduled_task_id, scheduled_for)`: una ejecución por ventana (SD-09) |
| status | text | — | `ck_task_run_status`: `running`, `succeeded`, `failed`, `skipped` |
| attempt | smallint | — | 1–4 (3 reintentos) |
| started_at | timestamptz | — | |
| finished_at | timestamptz | sí | en curso |
| error | text | sí | |

### 3.9 Módulo `reporting`

#### `report`
| Columna | Tipo | Nulo | Regla |
|---|---|---|---|
| report_id | uuid | — | PK |
| space_id | uuid | — | FK `space` |
| kind | text | — | `ck_report_kind`: `weekly`, `monthly`, `custom`, `bulletin` |
| period_start, period_end | date | — | |
| format | text | — | `ck_report_format`: `pdf`, `csv` |
| status | text | — | `ck_report_status`: `queued`, `running`, `ready`, `failed` |
| object_key | text | sí | hasta `ready` |
| origin_kind, origin_id | text, uuid | — | `user` o `task` (referencia lógica) |
| created_at | timestamptz | — | |
| claimed_at | timestamptz | sí | cuándo una réplica lo reclamó; un reporte a pedido en curso más de 15 min pasa a `failed` (SR-04) |
| finished_at | timestamptz | sí | |

Índices: `ix_report_space (space_id, created_at DESC)` (AP-30); `uq_report_task_origin (origin_id) WHERE origin_kind = 'task'` (un reporte por ejecución programada; inserción idempotente, SR-03).

#### `indicator_day`
| Columna | Tipo | Nulo | Regla |
|---|---|---|---|
| space_id | uuid | — | PK; FK `space` |
| indicator_code | text | — | PK; `IND-##` |
| day | date | — | PK |
| value | double precision | sí | nulo = «sin dato» |
| completeness | real | — | 0–1 (IND-22) |
| computed_at | timestamptz | — | |

Índices: PK (AP-05, AP-27).

### 3.10 Módulo `operations`

#### `work_item`
Tablero de tres columnas (D-24) con prioridad (DLT-019).

| Columna | Tipo | Nulo | Regla |
|---|---|---|---|
| work_item_id | uuid | — | PK |
| space_id | uuid | — | FK `space` |
| title | text | — | |
| description | text | — | |
| status | text | — | `ck_work_item_status`: `todo`, `in_progress`, `done` |
| priority | text | — | `ck_work_item_priority`: `low`, `medium`, `high` |
| assignee_id | uuid | sí | FK `app_user`; sin asignar |
| alert_id | uuid | sí | FK (space_id, alert_id) → `alert` (FE-21) |
| created_by | uuid | — | FK `app_user` o tarea (FE-18) |
| due_on | date | sí | sin fecha |
| created_at, updated_at | timestamptz | — | |
| closed_at | timestamptz | sí | |

Índice: `ix_work_item_board (space_id, status, priority)` (AP-30).

### 3.11 Módulo `integration`

#### `webhook`
| Columna | Tipo | Nulo | Regla |
|---|---|---|---|
| webhook_id | uuid | — | PK; `uq_webhook_space_id (space_id, webhook_id)` |
| space_id | uuid | — | FK `space` |
| url | text | — | `https://` |
| secret_ciphertext | bytea | — | clave HMAC-SHA256 cifrada (D-16) |
| event_types | text[] | — | |
| status | text | — | `ck_webhook_status`: `active`, `paused`, `disabled` |
| created_at | timestamptz | — | |

#### `webhook_delivery`
*Outbox* de entregas (D-16, SD-09).

| Columna | Tipo | Nulo | Regla |
|---|---|---|---|
| webhook_delivery_id | uuid | — | PK |
| space_id | uuid | — | |
| webhook_id | uuid | — | FK (space_id, webhook_id) → `webhook` |
| event_id | uuid | — | `uq_webhook_delivery_event (webhook_id, event_id)` |
| event_type | text | — | |
| payload | jsonb | — | |
| state | text | — | `ck_webhook_delivery_state`: `pending`, `retrying`, `delivered`, `dead` |
| attempts | smallint | — | 0–4 (1 + 3 reintentos) |
| next_attempt_at | timestamptz | — | |
| last_status | smallint | sí | sin respuesta aún |
| delivered_at | timestamptz | sí | |
| created_at | timestamptz | — | |

Índice: `ix_webhook_delivery_due (next_attempt_at) WHERE state IN ('pending','retrying')` (AP-24).

#### `api_client`
Clientes de la API pública (D-23).

| Columna | Tipo | Nulo | Regla |
|---|---|---|---|
| api_client_id | uuid | — | PK |
| name | text | — | |
| owner_id | uuid | — | FK `app_user` |
| key_prefix | text | — | `uq_api_client_prefix`; 8 caracteres visibles |
| key_hash | bytea | — | hash de la clave completa |
| scopes | text[] | — | subconjunto de `space:read`, `aggregates:read` [SUPUESTO] (pasos 1 y 2: mínimo privilegio de 03 y RNF-13; alcances de OAuth 2.0, RFC 6749 §3.3) |
| quota_per_minute | integer | — | |
| status | text | — | `ck_api_client_status`: `active`, `revoked` |
| created_at | timestamptz | — | |
| last_used_at, revoked_at | timestamptz | sí | |

Índice: `uq_api_client_prefix` (AP-21).

### 3.12 Módulo `identity`

#### `app_user`
Identidad anclada en (emisor, `sub`); el correo es un atributo (D-09).

| Columna | Tipo | Nulo | Regla |
|---|---|---|---|
| app_user_id | uuid | — | PK |
| issuer, subject | text | — | `uq_app_user_identity (issuer, subject)` |
| email | text | — | |
| display_name | text | — | |
| avatar_color | text | — | |
| role | text | — | `ck_app_user_role`: `user`, `operator`, `admin` |
| status | text | — | `ck_app_user_status`: `active`, `disabled`, `anonymized` |
| last_login_at | timestamptz | sí | nunca ingresó |
| created_at, updated_at | timestamptz | — | |

#### `space_assignment`
| Columna | Tipo | Nulo | Regla |
|---|---|---|---|
| app_user_id | uuid | — | PK (app_user_id, space_id) (AP-15); FK `app_user` |
| space_id | uuid | — | PK; FK `space` |
| created_at | timestamptz | — | |

#### `user_session`
| Columna | Tipo | Nulo | Regla |
|---|---|---|---|
| token_hash | bytea | — | PK; hash del identificador de la cookie (AP-19) |
| app_user_id | uuid | — | FK `app_user` |
| created_at, last_seen_at | timestamptz | — | `last_seen_at` se escribe como máximo una vez por minuto [SUPUESTO sin fuente] (paso 2 declarado en «Método de las decisiones de detalle», sin documento oficial citado) |
| idle_expires_at | timestamptz | — | + 8 h de inactividad |
| absolute_expires_at | timestamptz | — | + 7 días (`user`), + 12 h (`operator`, `admin`) [SUPUESTO] (paso 1: 03 D-09 «Sesión», que fija 7 días y 12 h como [SUPUESTO] del maestro) |
| mfa_verified | boolean | — | |
| ip_trunc | text | — | IP truncada |
| user_agent | text | — | |
| revoked_at | timestamptz | sí | |

Índice: `ix_user_session_user (app_user_id, created_at)` (AP-19: máximo 5 sesiones; el planificador purga las vencidas).

#### `totp_factor`
| Columna | Tipo | Nulo | Regla |
|---|---|---|---|
| app_user_id | uuid | — | PK; FK `app_user` (AP-20) |
| secret_ciphertext | bytea | — | secreto cifrado |
| confirmed_at | timestamptz | sí | inscripción pendiente |
| last_used_step | bigint | — | rechaza un código repetido |
| failed_attempts | smallint | — | 5 fallos → bloqueo |
| locked_until | timestamptz | sí | sin bloqueo; 15 min |
| recovery_codes | jsonb | — | 10 `{hash, used_at}` |
| created_at | timestamptz | — | |

### 3.13 Módulo `assistant`

#### `ai_call`
Metadatos de cada llamada al modelo, sin el texto (D-10).

| Columna | Tipo | Nulo | Regla |
|---|---|---|---|
| ai_call_id | uuid | — | PK |
| app_user_id | uuid | — | FK `app_user` |
| space_id | uuid | — | FK `space`; espacio que paga (tope 0,70 USD/mes) |
| ai_conversation_id | uuid | sí | referencia lógica; la conversación vence antes (30 d) |
| ts | timestamptz | — | |
| status | text | — | `ck_ai_call_status`: `reserved`, `succeeded`, `failed`, `refused` |
| model | text | — | |
| reserved_cost_usd | numeric(10,6) | — | costo máximo reservado antes de llamar |
| cost_usd | numeric(10,6) | sí | real, al terminar |
| tokens_in, tokens_out | integer | sí | al terminar |
| latency_ms | integer | sí | al terminar |
| result_id | uuid | — | aleatorio, `uq_ai_call_result` |

Índices: `ix_ai_call_user (app_user_id, ts DESC)` (AP-18: cuota diaria); `ix_ai_call_budget (space_id, ts) INCLUDE (reserved_cost_usd, cost_usd)` (AP-18: tope mensual atómico bajo `pg_advisory_xact_lock` por espacio); `brin_ai_call_ts USING brin (ts)` (03 D-04 (d); purga de 90 días; beneficio [POR MEDIR]).

#### `ai_conversation`
| Columna | Tipo | Nulo | Regla |
|---|---|---|---|
| ai_conversation_id | uuid | — | PK |
| app_user_id | uuid | — | FK `app_user` |
| space_id | uuid | — | FK `space` |
| title | text | — | |
| created_at, updated_at | timestamptz | — | |
| expires_at | timestamptz | — | `updated_at` + 30 d ⟦retención por confirmar⟧ |

Índice: `ix_ai_conversation_user (app_user_id, updated_at DESC)` (AP-28). El `admin` no lee conversaciones ajenas: el servicio filtra por `app_user_id` del solicitante.

#### `ai_message`
| Columna | Tipo | Nulo | Regla |
|---|---|---|---|
| ai_message_id | uuid | — | PK |
| ai_conversation_id | uuid | — | FK `ai_conversation` ON DELETE CASCADE |
| role | text | — | `ck_ai_message_role`: `user`, `assistant`, `tool` |
| content | text | — | |
| ai_call_id | uuid | sí | solo en respuestas del modelo |
| created_at | timestamptz | — | |

Índice: `ix_ai_message_conversation (ai_conversation_id, created_at)` (AP-28).

### 3.14 Módulo `shared`

#### `rate_bucket`
Cubo de fichas por sujeto (RNF-13). Tabla `UNLOGGED` [SUPUESTO] (paso 2: documentación de PostgreSQL, `CREATE TABLE … UNLOGGED`; el estado en PostgreSQL es de 03 D-13, paso 1): perderla en una caída solo reinicia los cupos.

| Columna | Tipo | Nulo | Regla |
|---|---|---|---|
| scope | text | — | PK; `ck_rate_bucket_scope`: `api_client`, `ip`, `login`, `ai`, y desde LOTE-F1-04 (`V202611251201__shared_rate_scopes.sql`) `node_msg` y `node_burst` (tasa por nodo en la ingesta, INV-15) y `command_user` y `command_node` (órdenes, LOTE-F1-06) |
| subject_key | text | — | PK; id del cliente, IP truncada o usuario |
| tokens | real | — | |
| refilled_at | timestamptz | — | |

Índice: PK (AP-22: `UPDATE ... RETURNING` atómico por petición).

#### `app_log`
Particionada por día en `ts` (D-18). Registro diagnóstico de la aplicación; no es tabla operativa.

| Columna | Tipo | Nulo | Regla |
|---|---|---|---|
| ts | timestamptz | — | PK (ts, app_log_id); clave de partición |
| app_log_id | uuid | — | PK |
| level | text | — | `ck_app_log_level`: `debug`, `info`, `warn`, `error` |
| module | text | — | módulo emisor |
| message | text | — | |
| correlation_id | uuid | sí | |
| msg_id | uuid | sí | mensaje de origen (RNF-20) |
| traceparent | text | sí | DLT-020 |
| context | jsonb | sí | |

Índices por partición: `ix_app_log_correlation (correlation_id) WHERE correlation_id IS NOT NULL` y `ix_app_log_msg (msg_id) WHERE msg_id IS NOT NULL` (AP-17); `brin_app_log_ts USING brin (ts)` (03 D-04 (d), AP-17); cursor `(ts, app_log_id)`.

### 3.15 Módulo `audit`

#### `audit_log`
Particionada por mes en `ts` (D-18). De solo inserción (FE-61, DLT-019), con tres capas:

1. **Privilegios.** `spazia_app` solo tiene `SELECT, INSERT`; no tiene `UPDATE`, `DELETE`, `TRUNCATE`, `REFERENCES` ni `TRIGGER`, y como no es dueño no puede `ALTER`, `DETACH PARTITION` ni `DROP`. Un intento suyo falla con SQLSTATE `42501` antes de llegar a la tabla.
2. **Guardián.** `audit_log_reject_mutation`: disparador de fila `BEFORE UPDATE OR DELETE` en la tabla padre (se clona a cada partición) y disparador de sentencia `BEFORE TRUNCATE` en la padre; lanza `RAISE EXCEPTION ... USING ERRCODE = '42501'`. Cubre al dueño cuando actúa sobre la tabla padre.
3. **Cambios de esquema.** Truncar, separar o borrar una partición concreta solo puede hacerlo `spazia_owner`, y ese rol solo lo usan las migraciones y el mantenimiento de `pg_partman`. Un control de la CI rechaza toda migración que contenga `UPDATE`, `DELETE`, `TRUNCATE`, `DETACH` o `DROP` sobre `audit_log` o sus particiones. La retención de 1 año es el único camino de borrado: `pg_partman` separa y borra la partición vencida como dueño, y eso no dispara el guardián porque no son operaciones de fila.

**Quién registra el intento.** El `RAISE` revierte la transacción, así que la base no puede dejar constancia en una tabla. Queda registrado así:
- El intento de la aplicación lo escribe la propia aplicación: el traductor de excepciones del módulo `audit` captura `42501` sobre `audit_log` y escribe, en una transacción nueva, una línea `error` en `app_log` (`module = 'audit'`, `correlation_id`, rol y operación).
- Todo intento, también el de una sesión directa del dueño, lo deja el registro del motor (`log_min_error_statement = error`, valor por defecto), que RDS exporta al servicio de registros.

Así queda cubierto el criterio de DLT-019: la base rechaza la operación y el intento queda registrado.

| Columna | Tipo | Nulo | Regla |
|---|---|---|---|
| ts | timestamptz | — | PK (ts, audit_log_id) |
| audit_log_id | uuid | — | PK |
| actor_kind | text | — | `ck_audit_log_actor`: `user`, `task`, `api_client`, `system` |
| actor_id | uuid | sí | nulo solo con `system` (referencia lógica: sobrevive al usuario) |
| action | text | — | |
| entity_type | text | — | |
| entity_id | uuid | sí | acciones sin entidad (ingreso) |
| space_id | uuid | sí | acciones globales |
| ip_trunc | text | sí | sin IP en tareas |
| correlation_id | uuid | sí | |
| detail | jsonb | — | sin contenido de conversaciones |

Índices: `ix_audit_log_actor (actor_id, ts DESC)` (AP-29); `brin_audit_log_ts USING brin (ts)` (03 D-04 (d), AP-29).

## 4. Patrones de acceso e índices

AP-01 a AP-18 son los de 03 D-04. AP-19 a AP-30 los crea este modelo para las consultas que el diseño ejecuta en cada petición o ciclo (SD-07); no existen en los maestros, así que quedan como delta propuesto (DLT-024, propuesto). Frecuencias ESTIMADAS para la carga de diseño.

| AP | Consulta | Tabla | Clave o índice | Frecuencia |
|---|---|---|---|---|
| AP-01 | estado actual de un espacio | `space_state` | PK (space_id, variable_id) | cada vista del Panel |
| AP-02 | estado de varios espacios | `space_state` | PK con `space_id = ANY($1)` | Panel de operador |
| AP-03 | serie por minuto ≤ 48 h | `reading_minute` | PK con poda de particiones | gráficos |
| AP-04 | serie por hora ≤ 31 días | `reading_hour` | PK (space_id, variable_id, hour) | gráficos |
| AP-05 | serie diaria e indicadores | `reading_day`, `indicator_day` | PK con `day` | informes |
| AP-06 | inserción idempotente | `reading_minute`, `occupancy_count` | PK natural + `ON CONFLICT` con regla `ts_skewed` | cada mensaje |
| AP-07 | actualización de agregados | `reading_hour`, `reading_day` | PK; recálculo desde el minuto | cada inserción que crea o reemplaza |
| AP-08 | espacio vigente de un nodo | `node_assignment` | `ix_node_assignment_open (node_id) WHERE upper_inf(valid)` | cada mensaje |
| AP-09 | alertas activas paginadas | `alert` | `ix_alert_active` parcial; cursor (opened_at, alert_id) | Panel |
| AP-10 | una alerta abierta por regla | `alert` | `uq_alert_open_rule` único parcial | cada evaluación |
| AP-11 | sin solapes en el calendario | `calendar_slot` | `ex_calendar_slot_overlap` | cada alta |
| AP-12 | disponibilidad por rango | `calendar_slot` | GiST de la exclusión | calendario |
| AP-13 | reservas del usuario | `reservation` | `ix_reservation_user` | «Mis reservas» |
| AP-14 | tareas vencidas | `scheduled_task` | `ix_scheduled_task_due` parcial | lote de 10 cada 30 s |
| AP-15 | espacios asignados | `space_assignment` | PK (app_user_id, space_id) | cada petición autorizada |
| AP-16 | órdenes pendientes de un nodo | `command` | `ix_command_pending` parcial | conexión y reintento |
| AP-16b | órdenes de sistema de un episodio de alerta | `command` | `uq_command_system_origin` parcial | apertura y cierre de alertas con alarma local |
| AP-17 | registro por correlación | `app_log` | B-tree parcial por `correlation_id` y `msg_id` + BRIN `ts`; cursor (ts, app_log_id) | diagnóstico |
| AP-18 | historial y cuota del asistente; unión telemetría-ocupación | `ai_call`; `reading_minute` + `occupancy_count` | `ix_ai_call_user`, `ix_ai_call_budget`; unión por PK | cada pregunta |
| AP-19 | validar sesión y limitar a 5 | `user_session` | PK `token_hash`; `ix_user_session_user` | cada petición |
| AP-20 | verificar el segundo factor | `totp_factor` | PK `app_user_id`; `last_used_step` | cada ingreso con TOTP |
| AP-21 | autenticar cliente de la API pública | `api_client` | `uq_api_client_prefix` y comparación del hash | cada petición pública |
| AP-22 | consumir una ficha | `rate_bucket` | PK (scope, subject_key) | cada petición limitada |
| AP-23 | notificaciones por enviar, bandeja y exportación ARCO | `notification` | `ix_notification_due` parcial; `ix_notification_recipient` | ciclo de 30 s; bandeja |
| AP-24 | entregas de webhook reintentables | `webhook_delivery` | `ix_webhook_delivery_due` parcial | ciclo de 30 s |
| AP-25 | nodos en silencio > 660 s y último latido | `node`, `node_heartbeat`, `node_event` | `ix_node_last_seen` parcial; PK (node_id, ts); `ix_node_event_node_ts` | barrido de 30 s (LOTE-F1-06, decisión 4) |
| AP-26 | barrido de órdenes vencidas (`created`, `sent`, `received`, `executing`) | `command` | `ix_command_expiry` parcial; `FOR UPDATE SKIP LOCKED` | barrido de 5 s (LOTE-F1-06, decisión 3) |
| AP-27 | series de ocupación por hora y día | `occupancy_hour`, `occupancy_day`, `indicator_day` | PK (space_id, zone_id, hour/day) | gráficos e informes |
| AP-28 | conversaciones y mensajes del usuario | `ai_conversation`, `ai_message` | `ix_ai_conversation_user`; `ix_ai_message_conversation` | asistente |
| AP-29 | auditoría por actor y fecha | `audit_log` | `ix_audit_log_actor` + BRIN `ts` | consola de auditoría, ARCO |
| AP-30 | listas por propietario | `space_photo`, `model_deployment`, `notice`, `report`, `work_item` | `uq_space_photo_position`, `ix_model_deployment_node`, `uq_model_deployment_active`, `ix_notice_published`, `ix_report_space`, `ix_work_item_board` | vistas de detalle |

Ningún índice existe sin un AP; la única excepción son las PK, UNIQUE y EXCLUDE que imponen un invariante o una regla de unicidad (INV-02, D-09, D-11). Los BRIN se apoyan además en 03 D-04 (d). Lista cerrada: todo índice del esquema tiene su nombre en este documento, y la prueba de R10 compara `pg_indexes` con esa lista.

## 5. Particiones, capas y retención

Particiones nativas por rango gestionadas con `partman.create_parent` en la migración del módulo dueño; `partman.run_maintenance_proc()` corre cada hora con `pg_cron` como `spazia_owner`; las tablas se crean **sin partición por defecto** (`p_default_table := false`): una fila fuera del rango falla la inserción y la ingesta la rechaza con motivo, en vez de acumular datos extraviados que además bloquearían la creación de la partición que los cubre; la primera partición es la que contiene `now() − retención`, de modo que el reenvío de 06 §9 cabe; la retención va en `partman.part_config` con `retention_keep_table = false`. La retención borra particiones enteras, nunca filas sueltas (R-47). Como una partición se borra solo cuando todo su intervalo venció, se conservan como máximo «retención + 1 intervalo»: con partición mensual y 90 días, entre 90 y 120 días (CALCULADO); con partición diaria y 30 días, entre 30 y 31.

| Tabla | Capa | Partición | Clave | Premake | Retención |
|---|---|---|---|---|---|
| `reading_minute` | caliente | mensual | `ts` | 3 | 90 días por defecto (30–90) |
| `occupancy_count` | caliente | mensual | `ts` | 3 | 90 días |
| `node_heartbeat` | caliente | mensual | `ts` | 3 | 30 días (R28, FE-101); la partición frontera se vacía con `purge_node_heartbeat` |
| `app_log` | caliente | diaria | `ts` | 7 | 30 días (RNF-20; trazas también, DLT-020) |
| `audit_log` | tibia | mensual | `ts` | 3 | 1 año |
| `reading_hour` | tibia | anual (03 D-04 (a)) | `hour` | 1 | 2 años (efectiva 2 a 3, CALCULADO) |
| `occupancy_hour` | tibia | anual (03 D-04 (a)) | `hour` | 1 | 2 años (efectiva 2 a 3) |
| `reading_day`, `occupancy_day`, `indicator_day` | tibia | ninguna | — | — | sin vencimiento [SUPUESTO de diseño] (paso 1: 03 D-04, tabla de capas, «día: sin vencimiento») |
| copia fría en S3 (formato columnar) | fría | por mes | — | — | 2 años y 4 volcados semanales |

Las tablas de bajo volumen no se particionan y las purga un procedimiento por tabla, `purge_<tabla>(p_batch integer DEFAULT 1000)`, que borra en lotes con `COMMIT` entre lotes y cada módulo dueño agenda cada hora con `pg_cron` como `spazia_owner` (trabajos `spazia_purge_<tabla>`; el tipo `purge` de `scheduled_task` podrá invocarlo [SUPUESTO] (paso 1: 03 D-04, pg_cron, y D-16, planificador con historial)) (excepción declarada a R-47, [SUPUESTO] (paso 3: DLT-025, aceptado); volumen ESTIMADO < 10⁴ filas/día):

| Tabla | Retención | Criterio |
|---|---|---|
| `node_event` | 30 días (R28, FE-101) | `received_at`; no se particiona para conservar `UNIQUE (node_id, msg_id)` global (INV-02), que una tabla particionada solo admite si incluye la clave de partición. 03 D-04 (a) la pone en la capa caliente con «separación de la partición vencida»: diverge (delta propuesto). Purgar a los 30 días no rompe la idempotencia: un mensaje solo puede volver a llegar mientras viva en la cola (14 días, SD-07) o en el nodo (identificadores atendidos 7 días; cola local de 7 días, RNF-07) |
| `ai_call` | 90 días | `ts` (BRIN) |
| `ai_conversation`, `ai_message` | 30 días ⟦por confirmar⟧ | `expires_at`; los mensajes caen en cascada |
| `command`, `notification`, `task_run` | 90 días [SUPUESTO] (paso 3: DLT-025, aceptado, purga por lotes con este criterio; plazo sujeto a la pregunta abierta de retención) | estado final y fecha |
| `webhook_delivery` | 30 días [SUPUESTO] (paso 3: DLT-025, aceptado; plazo sujeto a la pregunta abierta de retención) | `delivered`/`dead` y fecha |
| `user_session` | al vencer | `idle_expires_at` o `absolute_expires_at` |
| `reservation` y su `calendar_slot` | 12 meses ⟦por confirmar⟧ | `ends_at` |
| `app_user` inactivo | ⟦por confirmar⟧ | se anonimiza, no se borra |
| `report` | 2 años [SUPUESTO] (paso 3: DLT-025, aceptado; plazo sujeto a la pregunta abierta de retención) | archivo en S3 con la misma regla |

Granularidad de consulta (LOTE-F1-05): minuto si el rango cabe en 500 minutos, hora si cabe en 500 horas, día en otro caso; sobre 500 puntos el servicio aplica LTTB y conserva los extremos. La telemetría es consultable 30 días en la interfaz (RF-06). Las colas SQS retienen 14 días ambas (SD-07, CFL-021).

## 6. Columnas que admiten nulo

Toda tabla operativa tiene `space_id` NOT NULL y `status`/`state` con CHECK (X-03). Las columnas nulas se agrupan en cuatro motivos; ninguna es una columna de pertenencia o de estado salvo las tres excepciones al final.

| Motivo | Columnas |
|---|---|
| «Sin dato» (INV-03) | `reading_*.mean/min/max` (solo con `n = 0`), `occupancy_count.count/count_low/count_high` (solo con `skipped`/`error`), `occupancy_hour/day.mean/max`, `space_state.value/category`, `indicator_day.value`, `alert.trigger_value` |
| Todavía no ocurrió | `*_at` de transición (`sent_at`, `finished_at`, `checked_in_at`, `cancelled_at`, `acknowledged_at`, `closed_at`, `escalated_at`, `delivered_at`, `read_at`, `last_seen_at`, `last_login_at`, `last_run_at`, `revoked_at`, `confirmed_at`, `locked_until`, `published_at`), resultados (`result_code`, `cost_usd`, `tokens_*`, `latency_ms`, `last_status`, `last_error`, `error`, `object_key`, `thumb_key`) |
| No aplica al tipo de fila | `node.model_version_id` y métricas de inferencia sin cámara; `node_heartbeat.rssi_dbm`; `node_event.command_id`; `alert_rule.variable_id/threshold_*`; `notification.alert_id/recipient_rule_id`; `occupancy_count.model_version_id/skip_reason`; `work_item.assignee_id/alert_id/due_on`; `notice.closure_id/expires_at`; `ai_message.ai_call_id`; `ai_call.ai_conversation_id` |
| Opcional descriptivo o diagnóstico | `space.description/boundary_geojson`; `app_log.*` y `audit_log.entity_id/ip_trunc/correlation_id` |
| Excepciones de pertenencia (justificadas) | `command.space_id` (nodo sin asignar, solo `admin`); `scheduled_task.space_id` (tareas globales, con `ck_scheduled_task_scope`); `audit_log.space_id`/`actor_id` (acciones globales o del sistema); `ai_conversation.space_id` y `ai_block_event.space_id` (consulta global del asistente; F4, SPEC-019); `maintenance_plan_item.space_id` y `model_rollout.space_id` (catálogo de plataforma o despliegue a varios espacios; F4, SPEC-024) |

## 7. Inventario de datos personales (RS-04, 03 §8)

| Dato | Tabla y columna | Finalidad | Retención | Acceso |
|---|---|---|---|---|
| Identidad (emisor, `sub`), correo, nombre, color de avatar, rol | `app_user` | cuenta y autorización | mientras la cuenta exista; inactivas ⟦por confirmar⟧, luego anonimización | el titular; `admin` |
| Asignaciones a espacios | `space_assignment` | autorización por espacio | con la cuenta | `admin` |
| Sesiones (IP truncada, agente de usuario) | `user_session` | seguridad | hasta su vencimiento | el titular (cerrar sesiones) |
| Segundo factor (secreto cifrado, hashes de recuperación) | `totp_factor` | seguridad | con la cuenta | nadie lo lee en claro |
| Reservas | `reservation` | servicio | 12 meses ⟦por confirmar⟧ | el titular; `operator` de sus espacios; `admin` |
| Preferencias de canal y consentimientos | tabla de F3 (§9) | envío de avisos (FE-30) | con la cuenta | el titular |
| Notificaciones recibidas | `notification` | aviso | 90 días [SUPUESTO] (paso 3: DLT-025, aceptado; mismo plazo que en §5) | el titular |
| Metadatos del asistente | `ai_call` | cuota y costo | 90 días | el titular; `admin` (agregados) |
| Contenido de conversaciones | `ai_conversation`, `ai_message` | asistente | 30 días ⟦por confirmar⟧ | solo el titular; `admin` ve metadatos auditados |
| Auditoría (actor, IP truncada) | `audit_log` | responsabilidad | 1 año | `admin` |
| Registro de aplicación (identificadores, sin contenido) | `app_log` | diagnóstico | 30 días | `admin` |
| Clientes de API | `api_client.owner_id` | integración | hasta revocar | el titular; `admin` |
| Imágenes de personas | ninguna | — | nunca se guardan | — |

Encargado: el proveedor de correo; el flujo transfronterizo se informa en el aviso de privacidad. Los derechos ARCO (FE-94, F3) se atienden con exportación por `app_user_id` (AP-13, AP-23, AP-28, AP-29) y anonimización.

## 8. Dueño de cada tabla y orden de migración

Orden topológico de las migraciones iniciales `V1_<nn>__<module>_init.sql` (ADR-0002): una FK solo apunta a módulos anteriores.

| nn | Módulo | Tablas |
|---|---|---|
| 01 | `shared` | `rate_bucket`, `app_log` |
| 02 | `space` | `space`, `zone`, `variable_catalog`, `space_variable`, `space_photo` |
| 03 | `identity` | `app_user`, `space_assignment`, `user_session`, `totp_factor` |
| 04 | `devices` | `model_version`, `node`, `node_assignment`, `model_deployment`, `command`, `node_event`, `node_heartbeat` |
| 05 | `telemetry` | `reading_minute`, `reading_hour`, `reading_day`, `space_state` |
| 06 | `occupancy` | `occupancy_count`, `occupancy_hour`, `occupancy_day` |
| 07 | `booking` | `booking_policy`, `calendar_slot`, `reservation`, `closure`, `event` |
| 08 | `alerting` | `alert_rule`, `alert`, `recipient_rule` |
| 09 | `notification` | `notification`, `notice` |
| 10 | `scheduling` | `scheduled_task`, `task_run` |
| 11 | `reporting` | `report`, `indicator_day` |
| 12 | `operations` | `work_item` |
| 13 | `integration` | `webhook`, `webhook_delivery`, `api_client` |
| 14 | `assistant` | `ai_call`, `ai_conversation`, `ai_message` |
| 15 | `audit` | `audit_log` |
| 16 | `recommendation` | sin `V1` (sin tablas en F0); `recommendation_text` llega en F2 (`V202611261210`) |

Total: 47 tablas (35 del ER + 12 de SD-07). Tablas del marco, fuera del modelo de dominio: historial de migraciones y registro de publicación de eventos de Spring Modulith.

## 9. Tablas que agregan las fases

Funcionalidades del catálogo que necesitan almacenamiento fuera de las 47. Cada una entra con una migración aditiva de su módulo en la fase indicada (`plan/destinos.csv`); los nombres son [SUPUESTO] (paso 3: migraciones aditivas por módulo; un DLT si la fase cambia el QUÉ) y los fija la especificación de esa fase. Nada se recorta.

| Tabla prevista | Módulo | FE o SD | Fase |
|---|---|---|---|
| `allowed_domain` | `identity` | FE-83 | F2 |
| `allowed_email` (lista de correos permitidos, DLT-027 aceptado) | `identity` | SD-11 | F2 |
| `user_preference` (apariencia, FE-95) | `identity` | FE-95 | F2 |
| `channel_preference` y `consent` | `notification` | FE-30, FE-94 | F3 |
| `indicator_goal` | `reporting` | FE-86 | F3 |
| `message_template` | `notification` | FE-33 | F4 |
| `feature_flag` | `shared` | FE-84 | F4 |
| `space_template` | `space` | FE-81 | F5 |
| `waitlist_entry` | `booking` | FE-05 | F5 |
| `incident` | `operations` | FE-20 | F5 |
| `work_item_comment` (historial de estado en `audit_log`) | `operations` | FE-15 | F5 |
| `survey`, `survey_response` | `notification` | FE-38 | F5 |
| `recommendation_rule` | `recommendation` | según su fase | según su fase |

Las encuestas de FE-38 van a `notification` porque 06 §3 lo asigna así («destinatarios, canales, avisos, boletín, encuestas») y prevalece sobre este documento. `allowed_email` guarda la lista de correos permitidos de SD-11, administrada por `admin`; su nombre lo fija DLT-027 (aceptado el 2026-11-25).

**Creadas en F2 (LOTE-F2-01, contrato 1.5.0).** Con DLT-027 aceptado, los nombres de F2 dejan de ser supuestos:
- `identity` (`V202611261000`): `allowed_domain` (dominio en minúsculas, `ck_allowed_domain_format`); `allowed_email` (`uq_allowed_email_email`, correo en minúsculas ≤ 254, nota ≤ 120); `user_preference` (una fila por persona, `prefs` jsonb objeto con las claves de `PreferenceValues`, `version` ≥ 1 para la escritura con versión esperada). `app_user` suma el estado `pending` e `is_test_account`, con `ck_app_user_test_account` (solo el emisor reservado `urn:spazia:test-account`, ADR-0011); `user_session` suma `is_test`, con `ck_user_session_test_ttl` (≤ 2 h).
- `space` (`V202611261010`): `space_map_layer` (PK `space_id`, `layer`; bandas jsonb de 2 a 6; solo guarda lo que el operador cambia, los valores por defecto los calcula el servidor, SD-02, ADR-0012). `space_photo` suma el estado `pending` y `upload_expires_at`; `ck_space_photo_size` (1 B a 10 MiB), `ck_space_photo_ready` (una foto lista tiene medidas y variantes) y `ck_space_photo_pending`; índice parcial `ix_space_photo_pending` (ADR-0013).
- `booking` (`V202611261020`): `booking_policy.max_per_day_per_user` (por defecto 1 [SUPUESTO], `ck_booking_policy_daily`). X-03 y AP-10 se revisaron y no requieren cambios.
- `alerting` (`V202611261200`, LOTE-F2-05): `alert_rule.occupancy_ratio` con `ck_alert_rule_occupancy` e índice parcial `ix_alert_rule_enabled`.
- `recommendation` (`V202611261210`, LOTE-F2-05): `recommendation_text` (PK `space_id`, `recommendation_code`; texto 1–280 caracteres, `version` ≥ 1; sin fila rige el texto por defecto, FE-72, RF-14).

**Creadas en F3 (LOTE-F3-01, contrato 1.6.0).** Migraciones en serie, aditivas; `consent` se materializa como `notification_consent` (historial por canal con fecha y versión del aviso) más `channel_preference` (canal vigente):
- `alerting` (`V202611261300`): `recipient_rule.target_user_id` (persona concreta, FK a `app_user` con borrado en cascada) y `quiet_enabled` (por defecto verdadero); índice `ix_recipient_rule_user`. La escalada sigue en `alert_rule.escalation_minutes`.
- `notification` (`V202611261310`): índice único parcial `uq_notification_alert_recipient_channel` (`alert_id`, `recipient_id`, `channel`; INV-10, CP-11); `retry_until` y `digest_id`; orígenes `closure`, `report` y `bulletin` (`retry_until` lo asigna la aplicación al pasar a `pending_budget`); tablas `notification_email_budget` (día civil de Lima, tope y consumo, ADR-0016), `channel_preference` y `notification_consent`; procedimiento `purge_notification_email_budget` (90 días).
- `alerting` (`V202611261420`, LOTE-F3-05, contrato 1.7.0): `alert_rule.local_alarm` (FE-100). `devices` (`V202611261410`): `ck_command_origin` suma `system` e índice único parcial `uq_command_system_origin`.
- `reporting` (`V202611261320`): `report.sections` (seis códigos, `ck_report_sections`), `kind = daily`, `format = xlsx` (ADR-0015); tabla `indicator_goal` (PK `space_id`, `indicator_code`; sentido, umbrales de aviso y alerta con su orden; FE-86).
- `scheduling` (`V202611261330`): catálogo SD-09 completo (`partition_maintenance`, `daily_ops_report`), `run_at` y `title`, exactamente uno de `cron_expr` y `run_at` (`ck_scheduled_task_when`), tipos de plataforma solo globales (`ck_scheduled_task_global_kind`, DLT-017); `task_run.retry_at` (`ck_task_run_retry`).
- `devices` (`V202611261340`, `V202611261345`): `display_message` (FE-117; vigencia, estado, última orden emitida; purga a 90 días) y `node_onboarding` (FE-52, RNF-10; un alta en curso por nodo, identificador del certificado y nunca la clave privada).
- `operations` (`V202611261350`): `backup_drill` (RNF-08, CP-30; `ck_backup_drill_passed` exige RTO ≤ 1800 s y RPO ≤ 300 s; ADR-0017).
- Índices de consulta de F3: `ix_notification_digest`, `ix_notification_unread`, `ix_notification_consent_current`, `ix_scheduled_task_space`, `ix_task_run_retry`, `ix_task_run_task`, `ix_display_message_due`, `ix_display_message_space`, `uq_node_onboarding_active` (un alta en curso por nodo), `ix_node_onboarding_started` y `ix_backup_drill_started`.

**Creadas en F4 (LOTE-F4-01, contrato 1.11.0; SPEC-019 a SPEC-024).** Migraciones aditivas `V202611281000` a `V202611281320`, una por módulo:
- `assistant`, `identity`, `notification`, `reporting`, `integration`, `devices`, `space`, `occupancy`, `operations`: tablas y columnas fijadas en la sección «Contratos» de cada SPEC; `shared` (`V202611281150`) es el único dueño de `ck_rate_bucket_scope`.
- Claves foráneas compuestas nuevas (D-11): `count_quality_day -> zone (space_id, zone_id)`; `webhook_delivery_attempt -> webhook_delivery (space_id, webhook_delivery_id)` con `uq_webhook_delivery_space_id`; `api_client_usage_hour -> api_client_space (api_client_id, space_id)`; `validation_session -> validation_campaign (space_id, campaign_id)` con `uq_validation_campaign_space_id`.
- `space_id` nulo (§6): `ai_conversation`, `ai_block_event`, `maintenance_plan_item` y `model_rollout`.
- Índices nuevos: `brin_ai_question_created`, `ix_ai_block_event_layer`, `ix_ai_block_event_ts`, `ix_ai_call_question`, `ix_ai_question_reserved`, `ix_ai_question_space`, `ix_ai_question_user`, `ix_ai_tool_result_conversation`, `ix_ai_tool_result_expiry`, `ix_api_client_space_space`, `ix_count_quality_day_node`, `ix_daily_ops_report_date`, `ix_email_unsubscribe_token_use_used`, `ix_favorite_space_space`, `ix_maintenance_plan_item_due`, `ix_maintenance_plan_item_space`, `ix_model_deployment_rollout`, `ix_model_rollout_open`, `ix_notice_recipient_user`, `ix_notice_space_status`, `ix_notification_priority_due`, `ix_report_summary_space`, `ix_reservation_reminder_due`, `ix_snapshot_request_quota`, `ix_validation_campaign_space`, `ix_validation_session_campaign`, `ix_validation_session_due`, `ix_webhook_active_space`, `ix_webhook_delivery_webhook`, `ix_zone_set`, `uq_message_template_name`, `uq_validation_campaign_open`, `uq_webhook_delivery_event` (ahora parcial: solo la entrega original), `uq_work_item_plan_run`.
- `devices` (`V202611281400`, LOTE-F4-06; SPEC-023 R18, FE-57): `agent_deployment` y `agent_deployment_node`, actualización del agente por etapas, tablas de flota sin `space_id` (como `agent_release`); `ck_agent_deployment_finished` liga el cierre al estado. Índice `ix_agent_deployment_open (created_at) WHERE finished_at IS NULL` (sondeo de Jobs y nodo ocupado).
- `devices` (`V202611281700`, LOTE-F4-07; ADR-0024 P2, FE-67): `agent_release.params_schema jsonb` y `params_schema_sha256 text` (esquema de parámetros del conteo registrado con la versión del agente y SHA-256 de su forma canónica); `ck_agent_release_params_schema_type`, `_size` (≤ 8192 B), `_sha256` (hex de 64) y `_pair` (ambos o ninguno). Sin índice: se lee por `uq_agent_release_version`.
- `occupancy` (`V202611281710`, LOTE-F4-07; ADR-0024 P3, R11, R13): `occupancy_count.confidence` (la columna y su `CHECK` en la tabla madre se propagan a las particiones) y `validation_session_part (space_id, session_id, part, parts, samples, sums, received_at)`, PK `(session_id, part)` para que una parte repetida no sume dos veces (INV-02), FK compuesta `(space_id, session_id) -> validation_session` con `ON DELETE CASCADE` y la nueva `uq_validation_session_space_id` (D-11); `ck_validation_session_part_range` (1 ≤ part ≤ parts ≤ 12), `_samples` (1..60) y `_sums` (objeto ≤ 16 KB). Sin índice adicional: la consulta «partes de una sesión» usa el prefijo de la PK.
- Desvíos aceptados (DPR-037): `ck_zone_polygon` y `ck_notification_email_kind_required` no se crean (se validan en la aplicación); `zone.zone_set_version` lleva `DEFAULT 1`. La purga de 180 días de `email_unsubscribe_token_use` queda para LOTE-F4-04.

**Creadas en F5 (LOTE-F5-01, contrato `spazia-api` 1.16.0; SPEC-025 a SPEC-030).** Migraciones aditivas `V202611291000` a `V202611291080`, una por módulo y en serie:
- `booking` (`V202611291000`): `event` suma `capacity` (nulo = sin cupo), `registration_open`, `registered_count` y `held_count`, con `ck_event_capacity` como segunda barrera ante la concurrencia y `uq_event_space_id` (D-11). Tablas `event_registration` (inscripción con estado), `reservation_series` (días de la semana, intervalo en semanas, hora, duración, vigencia y zona horaria) y `reservation_series_occurrence` (una fila por fecha, con la reserva creada o el código de conflicto). `reservation` suma `series_id`, `released_at`, `release_reason` (`no_show` o `closure`) y `cancel_reason` (≤ 200). `booking_policy` suma `check_in_required` y `waitlist_offer_minutes` (5 a 1440). `waitlist_entry` es la lista de espera de un evento o de una franja (exactamente uno), con oferta y vencimiento; `ex_waitlist_entry_offer` impide dos ofertas solapadas de la misma franja (INV-04 no cambia).
- `booking` (`V202611292021`, LOTE-F5-02, DPR-082): `ck_reservation_released` pasa a regir en ambos sentidos (`released` exige `released_at` y `release_reason`; los demás estados los exigen nulos) tras completar las filas previas; índices `ix_reservation_no_show` (reservas `confirmed` sin *check-in*, para la tarea `no_show_release`) e `ix_event_registration_event` (inscritos de un evento en orden). `scheduling` (`V202611292022`) siembra las tres tareas globales de `booking`; `shared` (`V202611292023`) agrega el alcance `booking_user` a `rate_bucket`.
- `notification` (`V202611291010`): `notice` suma el estado `pending_approval`, el origen `assistant` y `rejection_reason`; `notification` suma el canal `telegram` y nuevos orígenes. Tablas `newsletter` (boletín ligado a una tarea, `uq_newsletter_task`), `newsletter_issue` (una edición por ventana, idempotencia D-16), `send_approval` (aprobación de envíos masivos de más de 200 destinatarios), `survey`, `survey_question`, `survey_response` (anónima: sin persona, sesión, IP ni hora, FE-38), `survey_participation` (solo registra que la persona ya respondió), `telegram_link`, `telegram_link_code` (solo el SHA-256 del código; purga a 24 h con `purge_telegram_link_code`) y `telegram_poll_state` (cursor del sondeo, una fila).
- `reporting` (`V202611291020`): `anomaly` (anomalías persistidas; `reference` nulo = sin referencia, INV-03), `official_uvi_forecast` (caché del pronóstico oficial del IUV), `open_dataset` y `open_dataset_space` (datos abiertos calculados desde los agregados horarios con `k_min` ≥ 5, ADR-0029). Purgas `purge_anomaly` (400 días) y `purge_official_uvi_forecast` (30 días) [SUPUESTO de SPEC-028].
- `devices` (`V202611291030`): `node` suma la baja (`decommissioned_at`, `decommission_reason`), el modo (`mode`, `mode_source`, `mode_changed_at`) y `fleet_group` (`canary` o `general`). Tablas `node_certificate` (identificador y vigencia, nunca la clave, RG-07; ADR-0028), `certificate_rotation` (rotación por CSR), `agent_deployment_stage` (etapa 1 = grupo de prueba) y `node_mode_profile` (intervalos de lectura, latido y captura por modo). `agent_deployment` suma umbral de aborto, promoción, etapa actual y motivo de aborto; `command` suma `maintenance_session_id` (referencia lógica a `operations`) y `result` (objeto ≤ 8192 B, ADR-0025).
- `space` (`V202611291040`): `space_template` (plantilla global, sin `space_id`, FE-27) y `space.template_id` con `template_version` (ambos o ninguno); semilla de cinco plantillas del sistema.
- `operations` (`V202611291050`): `incident` (solo texto), `asset`, `work_item_comment`, `work_item_event` (historial visible; actor nulo = la plataforma), `work_item_check` (lista de verificación) y `maintenance_session` (≤ 30 comandos, una abierta por nodo, ADR-0025). `work_item` suma `incident_id`, `asset_id`, `reminded_at` y `escalated_at`; `maintenance_plan_item` suma `priority` y `checklist` (≤ 30 rótulos). `V202611292210` (LOTE-F5-06) no cambia el esquema: siembra la tarea global `work_item_escalation`.
- `assistant` (`V202611291060`): `ai_proposed_action` (acción propuesta que solo se ejecuta con la confirmación de quien la originó, INV-09, DLT-047); `ai_settings` suma vigencia y cuotas de las propuestas [SUPUESTO].
- `identity` (`V202611291070`): interruptores `telegram` (encendido) y `sensorthings_facade` (apagado, ADR-0026). `scheduling` (`V202611291080`): tipos `waitlist_offers`, `no_show_release`, `reservation_series`, `newsletter` (por espacio), `telegram_poll`, `anomaly_scan` y `work_item_escalation` (los demás, solo globales, DLT-017).
- Claves foráneas compuestas nuevas (D-11): `event_registration -> event` y `waitlist_entry -> event (space_id, event_id)`; `reservation -> reservation_series` y `reservation_series_occurrence -> reservation_series (space_id, series_id)`; `newsletter_issue -> newsletter (space_id, newsletter_id)`; `survey_question`, `survey_response` y `survey_participation -> survey (space_id, survey_id)`; `work_item -> incident (space_id, incident_id)` y `work_item -> asset (space_id, asset_id)`. Así una tarea solo enlaza incidencias y activos de su espacio, y una inscripción solo apunta a un evento del mismo espacio.
- Índices nuevos y su consulta o invariante:

| Índice | Propósito |
|---|---|
| `uq_event_registration_active` | una inscripción vigente por persona y evento |
| `ix_event_registration_user` | «mis inscripciones» |
| `ix_reservation_series_user` | series de la persona |
| `ix_reservation_series` | reservas de una serie |
| `ix_reservation_series_occurrence_pending` | la tarea `reservation_series` toma ocurrencias pendientes por fecha |
| `uq_waitlist_entry_event_user`, `uq_waitlist_entry_slot_user` | una entrada en espera u ofrecida por persona y evento o franja |
| `ix_waitlist_entry_fifo` | orden de llegada de la espera del espacio |
| `ix_waitlist_entry_offer_expiry` | la tarea `waitlist_offers` vence ofertas |
| `ix_waitlist_entry_user` | entradas de la persona |
| `ix_newsletter_space` | boletines del espacio |
| `uq_send_approval_pending`, `ix_send_approval_pending` | una aprobación pendiente por aviso o edición; bandeja del admin por antigüedad |
| `ix_survey_space`, `ix_survey_response_survey` | encuestas del espacio; respuestas de una encuesta |
| `uq_telegram_link_code_open`, `ix_telegram_link_code_expiry` | un código vigente por persona; purga por vencimiento |
| `ix_anomaly_space_time` | anomalías del espacio, recientes primero |
| `ix_open_dataset_published`, `ix_open_dataset_space_space` | catálogo público; conjuntos de un espacio |
| `ix_node_fleet_group` | etapa 1 del despliegue (nodos vigentes del grupo) |
| `uq_node_certificate_active`, `uq_node_certificate_pending`, `ix_node_certificate_expiry` | un certificado activo y uno pendiente por nodo; vencimientos para `cert_expiry` |
| `uq_certificate_rotation_open`, `ix_certificate_rotation_node` | una rotación abierta por nodo; historial del nodo |
| `ix_command_maintenance_session` | comandos de una sesión de mantenimiento |
| `uq_space_template_name` | nombre de plantilla único sin distinguir mayúsculas |
| `ix_incident_space`, `ix_incident_reporter` | incidencias del espacio por estado; las de la persona |
| `uq_asset_space_name` | nombre de activo único por espacio (y su lista) |
| `uq_work_item_open_alert`, `uq_work_item_open_incident` | una tarea abierta por alerta y por incidencia |
| `ix_work_item_overdue`, `ix_work_item_asset` | la tarea `work_item_escalation` busca vencidas; tareas de un activo |
| `ix_work_item_comment_item`, `ix_work_item_event_item` | comentarios e historial de una tarea |
| `uq_maintenance_session_open`, `ix_maintenance_session_node` | una sesión abierta por nodo; historial del nodo |
| `ix_ai_proposed_action_pending` | cuota de propuestas pendientes por persona |
| `ix_ai_proposed_action_user` | bandeja de propuestas, recientes primero |
| `ix_ai_proposed_action_decided` | cuota diaria de confirmaciones (día civil de Lima) |
| `ix_ai_proposed_action_expiry` | vencimiento de pendientes |

La tabla resume los 43 índices de F5: los `uq_` imponen un invariante de unicidad y los `ix_` sirven a una consulta concreta de los servicios o de las tareas programadas.

FE-18 (plan de mantenimiento), FE-22 (mantenimiento que bloquea reservas), FE-57 (despliegue por etapas) y FE-59 (modos operativos) se resuelven con `scheduled_task`, `closure`, `model_deployment` y `command`, sin tablas nuevas.

**Registro de publicaciones de eventos (`event_publication`, módulo shared, LOTE-F1-06).** Tabla del marco Spring Modulith, sin `space_id`; restricción `ck_event_publication_status` sobre `status`; índices `event_publication_serialized_event_hash_idx` y `event_publication_by_completion_date_idx`. La retención de `node_heartbeat` y `node_event` es de 30 días por filas (`purge_node_heartbeat`, `purge_node_event`); `partman` mantiene particiones de 90 días.

## Método de las decisiones de detalle (AUD-F0-09)

Cada [SUPUESTO] de este documento es una decisión de detalle y cita su paso de `procesos/diseno_detalle.md` («Método»): paso 1 = el maestro lo dice; paso 2 = documentación oficial, con «Decisión:» y su motivo; paso 3 = ADR o DLT; paso 4 = nunca contra una D-##. Esta sección solo anota; no cambia ningún valor ni el esquema.

| Decisión de detalle | Paso | Decisión y motivo |
|---|---|---|
| `statement_timeout` de 5 s (conexiones) | 2 | Decisión: 5 s por consulta. Motivo: PostgreSQL documenta `statement_timeout` para acotar consultas colgadas; respeta el pool de 10 de DLT-008. |
| Lista `ck_space_kind` (`court`, `slab`, `park`, `pool`, `other`) | 1 y 2 | Decisión: lista cerrada con `other`. Motivo: parte de las plantillas de FE-81 (paso 1); un `CHECK` es la forma idiomática de PostgreSQL para una lista pequeña y estable (paso 2). |
| Estados de `reservation` (`ck_reservation_status`) | 1 y 2 | Decisión: cinco estados finitos. Motivo: derivan del flujo de reservas y de FE-22 (paso 1); se expresan con `CHECK` (paso 2). |
| `notification.recipient_id` es un `app_user` | 1 | Decisión: el destinatario es un usuario. Motivo: resuelve CFL-024; `recipient_rule_id` conserva la regla que lo eligió. |
| `scopes` de `api_client` (`space:read`, `aggregates:read`) | 1 y 2 | Decisión: dos alcances mínimos. Motivo: mínimo privilegio (paso 1); el patrón de alcances de OAuth 2.0, RFC 6749 §3.3 (paso 2). |
| `last_seen_at` una vez por minuto | 2 | Decisión: escritura espaciada. Motivo: evita una escritura por petición; basta para detectar inactividad. |
| Caducidad absoluta de sesión: 7 días (`user`), 12 h (`operator`, `admin`) | 1 y 2 | Decisión: tope absoluto además del de inactividad. Motivo: roles y sensibilidad de D-09 (paso 1); ASVS 5.0 pide caducidad absoluta de sesión (paso 2). |
| `rate_bucket` como tabla `UNLOGGED` | 2 | Decisión: sin registro de escritura anticipada. Motivo: PostgreSQL documenta `UNLOGGED` para datos descartables; perderla solo reinicia los cupos. |
| Sin vencimiento de `reading_day`, `occupancy_day`, `indicator_day` | 1 | Decisión: la capa tibia no se purga. Motivo: volumen diario bajo (D-04) y valor histórico; se revisa con PV-03. |
| Purga por lotes `purge_<tabla>(p_batch)` con `COMMIT` | 2 | Decisión: lotes de 1000. Motivo: los procedimientos con `COMMIT` por lote evitan transacciones largas y bloqueos prolongados. |
| Retención de `command`, `notification`, `task_run` (90 días), `webhook_delivery` (30 días) y `report` (2 años) | 2 | Decisión: valores propuestos hasta que el tesista responda la pregunta abierta de retención. Motivo: acotan el crecimiento sin cambiar el esquema, solo la configuración. |
| Tablas de las fases (FE-18, 22, 57, 59) | 3 | Decisión: migraciones aditivas por módulo. Motivo: DLT-023 a DLT-025 (propuestos); no tocan tablas existentes. |
