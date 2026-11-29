# SPEC-030 · Activos, plantillas de espacio, sesión de mantenimiento, fachada SensorThings y datos abiertos

| Campo | Valor |
|---|---|
| **Fase** | F5 (LOTE-F5-07; contratos en LOTE-F5-01) |
| **Estado** | borrador |
| **FE** | FE-62, FE-89, FE-26, FE-81, FE-90 |
| **RF** | RF-27, RF-21 (API pública) |
| **RNF** | RNF-11, RNF-19 |
| **NE** | NE-11 |
| **D** | D-23, D-16, D-25 |
| **INV** | INV-05, INV-06, INV-07, INV-08 |
| **PV/CP** | CP-41, CP-42 (propuestos por DLT-046) |
| **SD** | SD-14 (retiro de FE-26, FE-62, FE-89, superado por DLT-004) |
| **Deltas activos** | DLT-004 (FE-62, FE-89, FE-26 en N4), DLT-046 (propuesto: CP-41, CP-42), DLT-017, DLT-037 |
| **ADR** | ADR-0025 (sesión de mantenimiento por comandos), ADR-0026 (fachada SensorThings), ADR-0029 (datos abiertos) |
| **Fuentes leídas íntegras** | 02 §4.1 (RF-27), §5 (FE-81, FE-90), Anexo A.6.3 (retiros); 01 NE-11; 03 INV-05 a INV-08, D-23; `contracts/schemas/command-catalog.v1.json`, `command.v1`, `ack.v1`; `public-api.openapi.yaml` 1.1.1; DELTAS DLT-004, 017, 037, 046 |

Marcas: [SUPUESTO] valor decidido sin respaldo directo del diseño, configurable salvo que se diga.

## 1. Requisitos

**Historias por rol.**
- Como `operator`, quiero registrar los activos de mi espacio (bancas, luminarias, arcos, bebederos, el nodo) y enlazarlos a tareas, para saber qué se reparó y cuándo.
- Como `admin`, quiero crear un espacio desde una plantilla por tipo y editar después sus reglas, para replicar la plataforma en otro espacio sin rehacer la configuración (NE-11).
- Como `admin`, quiero abrir una sesión de mantenimiento de 30 min sobre un nodo para pedir diagnósticos cerrados, sin acceso remoto a la consola.
- Como integrador externo, quiero leer los datos públicos en el estándar OGC SensorThings 1.1, y como ciudadano, descargar conjuntos de datos abiertos sin datos personales.

**Requisitos (EARS).**
- **R1 (FE-26, CP-42).** Cuando un `operator` registra un activo en un espacio suyo, el sistema debe guardarlo con nombre (1–120), tipo (`furniture`, `lighting`, `sports_equipment`, `water`, `vegetation`, `signage`, `node`, `other` [SUPUESTO]), número de serie opcional (≤ 80), fecha de instalación opcional, ubicación descriptiva opcional (≤ 200) y estado (`active`, `out_of_service`, `retired`).
- **R2 (FE-26, CP-42).** Cuando se crea o edita una tarea con un activo, el sistema debe aceptarlo solo si el activo es del mismo espacio que la tarea; si es de otro espacio, 422 «El activo no pertenece a este espacio» sin cambios.
- **R3 (FE-26, CP-42).** Cuando se abre la ficha de un activo, el sistema debe listar sus tareas con título, estado y fecha de cierre, de la más reciente a la más antigua.
- **R4 (FE-26).** Un activo `retired` no se ofrece para tareas nuevas; los activos no se borran (conservan el historial) [SUPUESTO].
- **R5 (FE-81, RF-27, NE-11).** El sistema debe ofrecer al `admin` cinco plantillas iniciales, una por tipo (`slab_or_court` «Losa o cancha», `park` «Parque», `green_area_tables` «Área verde con mesas», `esplanade` «Explanada», `event_space` «Espacio de eventos»), cada una con: tipo de espacio, aforo de referencia, horario, zona horaria, variables activas, reglas de alerta por variable, política de reservas y si el espacio admite reservas.
- **R6 (FE-81).** Cuando `admin` crea un espacio con una plantilla, el sistema debe copiar su contenido al espacio, su política de reservas y sus reglas de alerta en la misma transacción y guardar la plantilla de origen y su versión; editar después el espacio no cambia la plantilla, y editar la plantilla no cambia espacios ya creados.
- **R7 (FE-81).** Cuando `admin` crea o edita una plantilla, el sistema debe validar su contenido contra `SpaceTemplateProfile` (422 si no cumple) e incrementar su versión en cada edición; las plantillas no se borran, se archivan.
- **R8 (FE-62, ADR-0025, INV-06).** Cuando `admin` abre una sesión de mantenimiento sobre un nodo con un motivo (10–200), el sistema debe crearla con vencimiento a los 30 min [SUPUESTO] desde la apertura, sin prórroga, y solo una abierta por nodo (409 si ya hay una).
- **R9 (FE-62, ADR-0025).** Mientras la sesión está abierta, el sistema debe admitir solo los comandos de la lista cerrada de §2.3, cada uno con su esquema de parámetros, hasta 30 por sesión [SUPUESTO]; todo otro tipo, texto libre o parámetro fuera de esquema responde 400, y con la sesión vencida o cerrada, 409.
- **R10 (FE-62, INV-06, INV-08).** Cuando el nodo recibe un comando de diagnóstico, debe ejecutarlo solo si trae `session_id` y `session_expires_at` futuros según su reloj (tolerancia 60 s), si el destino es él mismo y si el comando no venció (validez 60 s); si no, lo rechaza con código y no ejecuta nada; ninguna ruta del nodo abre consola, túnel, SSH ni puertos de entrada.
- **R11 (FE-62, INV-07).** Cuando el nodo responde un diagnóstico, debe devolver un resultado estructurado ≤ 8 KiB con los secretos y direcciones de red internas enmascarados; ningún diagnóstico captura ni devuelve imágenes.
- **R12 (FE-62).** Cuando la sesión se abre, recibe cada comando, se cierra o vence, el sistema debe dejar una fila en `audit_log` con actor, nodo, motivo o tipo de comando y resultado; al vencer, la tarea programada la marca `expired` en ≤ 1 min.
- **R13 (FE-89, ADR-0026, CP-41).** Mientras el interruptor `sensorthings_facade` está apagado (por omisión), el sistema debe responder 404 en todas las rutas `/sensorthings/v1.1/**`, con cualquier método.
- **R14 (FE-89, CP-41).** Mientras está encendido, el sistema debe responder solo `GET` con la misma clave `X-Api-Key`, ámbito de espacios, cuota y encabezados de límite que la API pública, 405 con `Allow: GET` a todo otro método, y 404 a entidades fuera del ámbito de la clave.
- **R15 (FE-89, CP-41).** Cuando se piden observaciones de un flujo de datos en un intervalo, el sistema debe devolver los mismos valores (media horaria, mín., máx., n) que `/api/public/v1/spaces/{space_id}/series` con `step=hour` para ese intervalo.
- **R16 (FE-89).** Cuando `admin` enciende o apaga la fachada, el sistema debe registrarlo en `audit_log`.
- **R17 (FE-90, ADR-0029).** Cuando `admin` publica un conjunto de datos abiertos, el sistema debe admitirlo solo sobre espacios con `public_data_enabled`, con granularidad `hour` o `day` (nunca menor que 1 h) y umbral de supresión k ≥ 5 (por omisión 5 [SUPUESTO]).
- **R18 (FE-90, ADR-0029).** Cuando alguien descarga un conjunto publicado, el sistema debe entregar solo agregados por espacio y periodo, sin reservas, personas, nodos, identificadores de dispositivo ni texto libre, suprimiendo (valor nulo y `suppressed=true`) toda celda de ocupación con conteo entre 1 y k − 1 y toda celda ambiental con menos de k minutos de datos.
- **R19 (FE-90).** El sistema debe servir los conjuntos publicados sin clave, en JSON y CSV, con licencia declarada (CC BY 4.0 [SUPUESTO]) y caché pública de 1 h, con límite por IP de 60 solicitudes por minuto [SUPUESTO] (429).

**Criterios de aceptación (dado/cuando/entonces).**
- **R1, R2, R3 (CP-42).** Dado un `operator` del espacio A, cuando registra la luminaria «Poste 3» en A y la enlaza a una tarea de A, entonces la ficha del activo lista la tarea con su estado; cuando intenta enlazar un activo de B a una tarea de A, entonces 422 y la tarea no cambia; cuando pide un activo de B (visible), 403; uno inexistente o de un espacio invisible, 404.
- **R4.** Dado un activo `retired`, cuando se crea una tarea con él, entonces 422.
- **R5, R6.** Dada la plantilla «Parque», cuando `admin` crea el espacio «Parque Norte» con ella, entonces el espacio tiene la política y las reglas de la plantilla; cuando cambia el aforo del espacio, la plantilla no cambia; cuando edita la plantilla, el espacio no cambia y la plantilla sube de versión.
- **R7.** Dado un perfil con una variable inexistente en `variable_catalog`, cuando se guarda la plantilla, entonces 422.
- **R8, R9, R12.** Dado un reloj fijo, cuando `admin` abre una sesión y pide `diag_system_status`, entonces 202 y el resultado llega en el *ack*; a los 30 min 1 s, cuando pide otro, entonces 409 y la sesión figura `expired`; hay filas de auditoría de apertura, comando y vencimiento; un `operator` que intenta abrirla recibe 403.
- **R9.** Dado un cuerpo con tipo `shell` o con `params.command`, cuando se envía, entonces 400 y nada sale al nodo.
- **R10 (emulador).** Dado un comando de diagnóstico sin `session_id` o con `session_expires_at` pasado, cuando el nodo emulado lo recibe, entonces lo rechaza con `ack` `rejected` y código `session_invalid`; con otro `node_id`, `wrong_target`.
- **R11.** Dado `diag_tail_logs` con 100 líneas que contienen un patrón de secreto de prueba, cuando el nodo responde, entonces el resultado mide ≤ 8 KiB y el patrón aparece enmascarado.
- **R13, R14, R16 (CP-41).** Dado el interruptor apagado, cuando se pide `GET /sensorthings/v1.1/Things`, entonces 404; al encenderlo, hay 1 fila de auditoría, la misma ruta responde 200 solo con los espacios del ámbito de la clave y `POST /sensorthings/v1.1/Things` responde 405.
- **R15 (CP-41).** Dado un intervalo de 24 h, cuando se comparan `Datastreams(...)/Observations` y `/series?step=hour`, entonces cada media, mínimo, máximo y n coinciden.
- **R17, R18.** Dado un conjunto horario de ocupación con una hora de 3 personas y otra de 12, cuando se descarga con k = 5, entonces la primera celda es nula con `suppressed=true` y la segunda vale 12; un intento de publicar con granularidad de 15 min o k = 3 responde 400.
- **R19.** Dada la 61.ª solicitud de una IP en un minuto, cuando se pide un conjunto, entonces 429; dado `Accept: text/csv`, entonces CSV con encabezado y la columna `suppressed`.

**Fuera de alcance.** Escritura o `$expand` profundo en SensorThings (solo un nivel); MQTT de SensorThings; versión 2.0 del estándar; consola, túnel, SSH o VPN hacia el nodo (A.6.3, ADR-0025); inventario contable o depreciación de activos; datos abiertos con granularidad menor que 1 h o con reservas; prórroga de sesiones.

## 2. Diseño

### 2.1 Contratos (CERRADOS)

**`spazia-api` 1.16.0** (aditivo; ver SPEC-028 §2.1). `x-scope` como en SPEC-028 y SPEC-029. Toda operación lleva 400, 401, 403, 404 y 429 más los listados. Rutas bajo `/api/v1`.

| operationId | Método y ruta | x-roles · x-scope | Éxito | Además |
|---|---|---|---|---|
| `listSpaceAssets` | GET `/spaces/{space_id}/assets` (`status`, `kind`, `cursor`) | operator, admin · space | 200 `AssetPage` | — |
| `createAsset` | POST `/spaces/{space_id}/assets` | operator, admin · space | 201 `Asset` | 409 nombre repetido en el espacio |
| `getAsset` | GET `/spaces/{space_id}/assets/{asset_id}` | operator, admin · space | 200 `AssetDetail` | — |
| `updateAsset` | PATCH `/spaces/{space_id}/assets/{asset_id}` | operator, admin · space | 200 `Asset` | 409 nombre repetido |
| `createWorkItem`, `updateWorkItem` (aditivo) | rutas vigentes, campo `asset_id` | sin cambio | sin cambio | 422 activo de otro espacio o retirado |
| `listSpaceTemplates` | GET `/space-templates` (`status`) | admin · global | 200 `SpaceTemplate[]` | — |
| `createSpaceTemplate` | POST `/space-templates` | admin · global | 201 `SpaceTemplate` | 409 nombre repetido; 422 perfil inválido |
| `getSpaceTemplate` | GET `/space-templates/{template_id}` | admin · global | 200 `SpaceTemplate` | — |
| `updateSpaceTemplate` | PATCH `/space-templates/{template_id}` (incluye `status` `archived`) | admin · global | 200 `SpaceTemplate` | 409 archivada; 422 perfil inválido |
| `createSpace` (aditivo) | POST `/spaces`, campo opcional `template_id` | sin cambio | sin cambio | 409 plantilla archivada; 404 plantilla inexistente |
| `openMaintenanceSession` | POST `/nodes/{node_id}/maintenance-sessions` {`reason` 10–200} | admin · global | 201 `MaintenanceSession` | 409 ya hay una abierta o nodo dado de baja |
| `listNodeMaintenanceSessions` | GET `/nodes/{node_id}/maintenance-sessions` (`cursor`) | admin · global | 200 `MaintenanceSessionPage` | — |
| `getMaintenanceSession` | GET `/maintenance-sessions/{session_id}` | admin · global | 200 `MaintenanceSession` | — |
| `closeMaintenanceSession` | POST `/maintenance-sessions/{session_id}/close` | admin · global | 200 `MaintenanceSession` | 409 ya cerrada o vencida |
| `runMaintenanceCommand` | POST `/maintenance-sessions/{session_id}/commands` `MaintenanceCommandRequest` | admin · global | 202 `MaintenanceCommand` | 409 sesión no abierta; 422 tope de 30 |
| `listMaintenanceCommands` | GET `/maintenance-sessions/{session_id}/commands` | admin · global | 200 `MaintenanceCommand[]` | — |
| `listOpenDatasetsAdmin` | GET `/open-data/datasets` | admin · global | 200 `OpenDatasetAdmin[]` | — |
| `createOpenDataset` | POST `/open-data/datasets` | admin · global | 201 `OpenDatasetAdmin` | 409 `slug` repetido; 422 espacio sin datos públicos o ya publicado en otra granularidad para el mismo tipo (ADR-0029) |
| `getOpenDatasetAdmin` | GET `/open-data/datasets/{dataset_id}` | admin · global | 200 `OpenDatasetAdmin` | — |
| `updateOpenDataset` | PATCH `/open-data/datasets/{dataset_id}` (incluye `status` `published` o `withdrawn`) | admin · global | 200 `OpenDatasetAdmin` | 409 transición inválida |
| `setFeatureSwitch` (aditivo) | ruta vigente; el enum `switch_key` suma `sensorthings_facade` | sin cambio | sin cambio | — |

**Esquemas `spazia-api`.**
- `Asset` {`asset_id` (readOnly), `space_id` (readOnly), `name` 1–120, `kind` enum (R1), `serial` ≤ 80 o null, `installed_on` date o null, `location_note` ≤ 200 o null, `status` enum [`active`, `out_of_service`, `retired`], `created_at`, `updated_at`}. `AssetDetail` = `Asset` + `work_items` array ≤ 100 de `WorkItemLink` + `closed_at`. `AssetPage`.
- `SpaceTemplate` {`template_id`, `name` 1–80, `template_kind` enum (R5), `description` ≤ 500, `version` entero ≥ 1 (readOnly), `status` enum [`active`, `archived`], `system` boolean (readOnly; las cinco iniciales), `profile` `SpaceTemplateProfile`, `updated_at`}. `SpaceTemplateProfile` {`space_kind` enum de `space.kind` [`court`, `slab`, `park`, `pool`, `other`], `capacity` 1–5000, `timezone` IANA, `opening_hours` (mismo esquema que `Space`), `reservable` boolean, `variables` array 1–12 de códigos de `variable_catalog`, `alert_rules` array ≤ 24 de {`variable`, `operator` enum [`gt`, `lt`], `threshold` number, `duration_minutes` 1–240, `severity` enum vigente de reglas}, `booking_policy` (mismos campos y límites que la política vigente)}.
- `MaintenanceSession` {`session_id`, `node` {`node_id`, `name`}, `space` {`space_id`, `name`}, `reason`, `state` enum [`open`, `closed`, `expired`], `opened_by` {`display_name`}, `opened_at`, `expires_at`, `closed_at` o null, `commands_used` entero, `commands_max` const 30}.
- `MaintenanceCommandRequest` {`type` enum de la lista cerrada (§2.3), `params` `oneOf` por tipo; `additionalProperties: false` en cada variante}. `MaintenanceCommand` {`command_id`, `type`, `state` (estados vigentes del catálogo), `created_at`, `acked_at` o null, `result` `DiagnosticResult` o null, `code` o null}.
- `OpenDatasetAdmin` {`dataset_id`, `slug` `^[a-z0-9-]{3,60}$`, `title` ≤ 120, `description` ≤ 1000, `kind` enum [`environment`, `occupancy`], `granularity` enum [`hour`, `day`], `variables` array (solo `environment`), `space_ids` array 1–20, `k_min` entero ≥ 5 (por omisión 5), `license` const `CC-BY-4.0`, `from` date, `to` date o null (abierto), `status` enum [`draft`, `published`, `withdrawn`], `published_at` o null}.

**`public-api` 1.2.0** (aditivo sobre 1.1.1; `x-roles: [anonymous]`, sin `X-Api-Key`; 503 si `public_api` apagado, igual que el resto):

| operationId | Ruta (GET) | Éxito | Además |
|---|---|---|---|
| `listOpenDatasets` | `/api/public/v1/open-data/datasets` | 200 `OpenDataset[]` | 429 |
| `getOpenDataset` | `/api/public/v1/open-data/datasets/{slug}` | 200 `OpenDataset` | 404 no publicado o retirado |
| `getOpenDatasetRows` | `/api/public/v1/open-data/datasets/{slug}/rows` (`from`, `to` ≤ 366 días, `cursor`, `limit` ≤ 5000; `Accept` `application/json` o `text/csv`) | 200 `OpenDatasetRowPage` o CSV | 400, 404, 406, 429 |

`OpenDataset` {`slug`, `title`, `description`, `kind`, `granularity`, `variables`, `spaces` [{`name`, `district` o null}], `license`, `k_min`, `from`, `to`, `updated_at`}. `OpenDatasetRow` {`period_start` date-time, `space` nombre, `variable` (o `occupancy`), `value` number o null, `min` o null, `max` o null, `n` entero o null, `suppressed` boolean}. `Cache-Control: public, max-age=3600`.

**`sensorthings` 1.0.0** (archivo nuevo `contracts/openapi/sensorthings.openapi.yaml`; ADR-0026). Solo `GET`; `X-Api-Key` y `x-scopes: [space:read, aggregates:read]` como la API pública; respuestas 200, 400 (consulta no admitida), 401, 403, 404 (también con el interruptor apagado), 405 (`Allow: GET`), 429, 503. Rutas bajo `/sensorthings/v1.1`: `Things`, `Things({id})`, `Things({id})/Datastreams`, `Things({id})/Locations`, `Locations`, `Locations({id})`, `Datastreams`, `Datastreams({id})`, `Datastreams({id})/Observations`, `ObservedProperties`, `ObservedProperties({id})`, `Sensors`, `Sensors({id})`, `Observations({id})` (14 operaciones `getSta*`). Parámetros: `$top` 1–100 (por omisión 100), `$skip` ≥ 0, `$count` boolean, `$orderby` solo `phenomenonTime asc|desc`, `$filter` solo `phenomenonTime ge|le <ISO-8601>` unidos por `and`, `$select` de propiedades del nivel, `$expand` de un nivel; todo lo demás → 400. Correspondencia: `Thing` = espacio con datos públicos en el ámbito (`@iot.id` = `space_id`); `Location` = ubicación del espacio (GeoJSON `Point` si el espacio tiene coordenadas; si no, `Location` sin `location` [SUPUESTO]); `ObservedProperty` = variable de `variable_catalog` más `occupancy`; `Sensor` = clase de medición genérica por variable, sin identificadores de nodo; `Datastream` = (espacio, variable) con `observationType` `OM_Measurement` y `unitOfMeasurement` del catálogo (`@iot.id` = `{space_id}~{variable}`); `Observation` = agregado horario (`phenomenonTime` intervalo de la hora, `result` = media, `parameters` {`min`, `max`, `n`}; `@iot.id` = `{datastream}~{epoch_hour}`). `@iot.nextLink` para paginar.

**Contratos del nodo** (`contracts/schemas/`, cambios aditivos):
- `command-catalog.v1.json`: clase nueva `diagnostic` (`validity_s` 60, `roles` [`admin`], `requires_session` true, `max_resends` 1) con los siete tipos de §2.3; `restart_service`, `sync_time` y `flush_queue` siguen en `maintenance` y además se admiten dentro de una sesión.
- `command.v1.schema.json`: el enum `type` suma los siete tipos; `params` de la clase `diagnostic` exige `session_id` (uuid) y `session_expires_at` (date-time).
- `ack.v1.schema.json`: suma `result` opcional que referencia `diagnostic-result.v1.schema.json`; el patrón de `code` admite `session_invalid` y `wrong_target`.
- Nuevo `diagnostic-result.v1.schema.json`: {`type`, `collected_at`, `truncated` boolean, `data` `oneOf` por tipo}, tamaño serializado ≤ 8192 bytes.

### 2.2 Módulos y puertos
- `operations/internal/assets`: activos y su enlace; puerto publicado **`operations.api.Assets`** (`Optional<AssetRef> find(UUID spaceId, UUID assetId)`, `boolean usable(UUID spaceId, UUID assetId)`), usado por el tablero (SPEC-029).
- `space/internal/templates`: plantillas; puerto **`space.api.SpaceTemplates`** (`Optional<TemplateSnapshot> snapshot(UUID templateId)`). La creación del espacio con plantilla copia la política (`booking`) y las reglas (`alerting`) mediante el evento interno `SpaceCreatedFromTemplate` (`space_id`, `template_id`, `version`, `profile`), consumido en la misma transacción por `booking` y `alerting` (`@TransactionalEventListener(BEFORE_COMMIT)` [SUPUESTO]; `space` solo depende de `shared`, por eso no puede llamarlos).
- `operations/internal/session`: sesión de mantenimiento (ADR-0025); envía los comandos por **`devices.api.MaintenanceCommands`** (`CommandRef send(UUID nodeId, DiagnosticType t, JsonNode params, UUID sessionId, Instant sessionExpiresAt, UUID actorId)`, `List<CommandView> list(UUID sessionId)`), implementado en `devices/internal/maintenance` sobre la cola de comandos vigente (`operations → devices` ya está permitida).
- `integration/internal/sensorthings`: fachada de solo lectura sobre los mismos servicios de la API pública (`reporting` para series), detrás del filtro de interruptor (ADR-0026).
- `reporting/internal/opendata` y `integration` (rutas públicas): puerto **`reporting.api.OpenData`** (`Page<OpenDatasetRow> rows(String slug, LocalDate from, LocalDate to, Cursor c)`); la supresión se aplica en `reporting`, no en la capa web (ADR-0029).
- `edge/spazia_node/maintenance.py` (ejecutores de diagnóstico) y `dispatch.py` (enrutamiento por clase y comprobación de sesión).

### 2.3 Lista cerrada de comandos de la sesión (sin consola)

| Tipo | Parámetros | Devuelve |
|---|---|---|
| `diag_system_status` | — | tiempo encendido, carga, memoria y disco (%), temperatura del procesador, versión del agente y del modelo |
| `diag_service_status` | `service` ∈ {`node`, `agent`, `time_sync`, `broker_client`} [SUPUESTO: nombres lógicos que el nodo mapea a sus servicios] | estado, tiempo en ese estado, reinicios en 24 h |
| `diag_network` | — | tipo de enlace, intensidad de señal, latencia al *broker* (3 pruebas), bytes en 1 h; direcciones internas enmascaradas |
| `diag_queue_status` | — | mensajes en cola local, más antiguo, último envío correcto |
| `diag_tail_logs` | `service` (mismo enum), `lines` 1–100, `level` ∈ {`warning`, `error`} | líneas recientes con secretos enmascarados por los patrones del nodo; `truncated` si excede 8 KiB |
| `diag_sensor_read` | `variable` código ambiental | una lectura instantánea y su calidad; la cámara está excluida (INV-07) |
| `diag_clock` | — | desfase frente al servidor de hora, fuente, última sincronización |
| `restart_service`, `sync_time`, `flush_queue` | los vigentes del catálogo | *ack* vigente |

No existe tipo genérico, argumento de línea de órdenes ni ruta de archivo; añadir un tipo exige cambio de contrato y ADR.

### 2.4 Datos y migraciones (LOTE-F5-01)
- `operations` · **`asset`**: `asset_id uuid PK`, `space_id uuid NOT NULL FK space`, `name text NOT NULL CHECK char_length 1–120`, `kind text NOT NULL CHECK IN (R1)`, `serial text CHECK char_length ≤ 80`, `installed_on date`, `location_note text CHECK char_length ≤ 200`, `status text NOT NULL DEFAULT 'active' CHECK IN ('active','out_of_service','retired')`, `created_by uuid NOT NULL FK app_user`, `created_at`, `updated_at timestamptz NOT NULL DEFAULT now()`; `UNIQUE (space_id, asset_id)` (destino de la FK compuesta de `work_item`), `UNIQUE (space_id, lower(name))` como índice único; la FK `work_item (space_id, asset_id) → asset (space_id, asset_id)` garantiza el mismo espacio en la base.
- `operations` · **`maintenance_session`**: `session_id uuid PK`, `node_id uuid NOT NULL FK node`, `space_id uuid NOT NULL FK space`, `opened_by uuid NOT NULL FK app_user`, `reason text NOT NULL CHECK char_length 10–200`, `opened_at timestamptz NOT NULL DEFAULT now()`, `expires_at timestamptz NOT NULL`, `CHECK (expires_at > opened_at AND expires_at <= opened_at + interval '30 minutes')`, `state text NOT NULL DEFAULT 'open' CHECK IN ('open','closed','expired')`, `closed_at timestamptz`, `closed_by uuid FK app_user`, `commands_used smallint NOT NULL DEFAULT 0 CHECK 0–30`, `CHECK ((state = 'open') = (closed_at IS NULL))`; índice único parcial `uq_maintenance_session_open (node_id) WHERE state = 'open'`; índice (`node_id`, `opened_at DESC`). `devices` · la tabla de comandos suma `maintenance_session_id uuid NULL` y `result jsonb NULL CHECK octet_length ≤ 8192` (sin FK entre módulos; se valida en la aplicación).
- `space` · **`space_template`**: `template_id uuid PK`, `name text NOT NULL CHECK char_length 1–80`, `template_kind text NOT NULL CHECK IN ('slab_or_court','park','green_area_tables','esplanade','event_space')`, `description text CHECK char_length ≤ 500`, `profile jsonb NOT NULL CHECK jsonb_typeof = 'object'`, `version integer NOT NULL DEFAULT 1 CHECK ≥ 1`, `status text NOT NULL DEFAULT 'active' CHECK IN ('active','archived')`, `system boolean NOT NULL DEFAULT false`, `updated_by uuid`, `created_at`, `updated_at`; índice único sobre `lower(name)`; semilla de las cinco plantillas del sistema con valores [SUPUESTO] documentados en la migración. `space` suma `template_id uuid NULL FK space_template` y `template_version integer NULL`, `CHECK ((template_id IS NULL) = (template_version IS NULL))`.
- `reporting` · **`open_dataset`**: `dataset_id uuid PK`, `slug text NOT NULL UNIQUE CHECK (~ '^[a-z0-9-]{3,60}$')`, `title text NOT NULL CHECK char_length 1–120`, `description text CHECK char_length ≤ 1000`, `kind text NOT NULL CHECK IN ('environment','occupancy')`, `granularity text NOT NULL CHECK IN ('hour','day')`, `variables text[] NOT NULL DEFAULT '{}'`, `k_min smallint NOT NULL DEFAULT 5 CHECK (k_min >= 5)`, `license text NOT NULL DEFAULT 'CC-BY-4.0'`, `period_from date NOT NULL`, `period_to date`, `status text NOT NULL DEFAULT 'draft' CHECK IN ('draft','published','withdrawn')`, `published_at timestamptz`, `published_by uuid`, `created_at`, `updated_at`, `CHECK ((status = 'published') <= (published_at IS NOT NULL))`. **`open_dataset_space`**: (`dataset_id` FK ON DELETE CASCADE, `space_id` FK space), PK compuesta. Las filas se calculan de los agregados horarios vigentes; no se copian datos.
- `identity` · `feature_switch.switch_key` suma `'sensorthings_facade'` en su CHECK y la semilla `enabled = false`.

### 2.5 Seguridad
- Activos: DLT-017 y DLT-037 como el tablero. Plantillas, sesiones y datos abiertos: solo `admin`; la apertura de sesión revalida que el nodo esté activo y en un espacio (INV-06: el comando lleva el `node_id` destino y el nodo comprueba que es él).
- Sesión: sin canal de entrada al nodo; los comandos viajan por la cola MQTT saliente vigente con su validez y `command_id` (INV-08: a lo sumo una ejecución). Los resultados se muestran al `admin` sin direcciones ni secretos.
- Fachada y datos abiertos: solo agregados ≥ 1 h de espacios con `public_data_enabled`; sin datos personales (ADR-0026, ADR-0029); el CDN y la ruta `/sensorthings/` se añaden a la IaC en el mismo lote.

### 2.6 Observabilidad
Métricas `spazia_maintenance_sessions_total{outcome}`, `spazia_maintenance_commands_total{type,state}`, `spazia_sensorthings_requests_total{status}`, `spazia_open_data_rows_suppressed_total`; auditoría según R12 y R16.

## 3. Tareas

| N.º | Tarea | Cubre | Prueba clave |
|---|---|---|---|
| T1 | Migraciones (`operations`, `space`, `reporting`, `identity`, `devices`) y esquemas del nodo | todos | Flyway sobre F4; arnés de contratos con cambios aditivos |
| T2 | Activos y enlace con tareas | R1–R4 | CP-42; FK compuesta rechaza otro espacio |
| T3 | Plantillas y creación de espacio con plantilla | R5–R7 | copia en una transacción; ediciones independientes |
| T4 | Sesión de mantenimiento en la nube (apertura, tope, vencimiento, auditoría) | R8, R9, R12 | reloj fijo 30 min 1 s → 409 y `expired` |
| T5 | Diagnósticos en el nodo y emulador (`maintenance.py`, `dispatch.py`) | R10, R11 | `session_invalid`, `wrong_target`; ≤ 8 KiB; enmascarado |
| T6 | Fachada SensorThings con interruptor | R13–R16 | CP-41 completo; igualdad con `/series` |
| T7 | Datos abiertos: administración, filas y supresión | R17–R19 | celda 3 → nula; 15 min o k = 3 → 400; 429 por IP |
| T8 | Web: activos (operador), plantillas y sesión (administrador), conjuntos abiertos | R1–R9, R17 | componente sin identificadores; axe sin violaciones |

## 4. Verificación
- **Comandos.** `./mvnw -B -ntp verify`; `python -X utf8 contracts/harness/run.py`; `python -X utf8 scripts/ci/validate_contracts.py`; en `edge/`: `python -m ruff check . && python -m pytest -q`; `npm run lint && npm test`; `tofu fmt -check -recursive infra` y `tofu validate` por la ruta nueva.
- **Resultado esperado.** Todo en verde; la fachada apagada en prod salvo durante la medición de CP-41, que la vuelve a apagar.
- **Filas de evidencia previstas.** EV de CP-41 (apagado 404, encendido 200, POST 405, igualdad de valores), EV de CP-42, EV de FE-62 (vencimiento a 30 min con reloj fijo y una sesión real en el nodo emulado en la nube), EV de FE-81 (espacio creado desde plantilla), EV de FE-90 (descarga con celdas suprimidas). Números en LOTE-F5-08.
- **Capturas previstas.** FIG de la ficha de activo, del asistente de creación con plantilla y de la sesión de mantenimiento con su cuenta regresiva (`admin`, 1280 px).

## 5. Antecedente en el prototipo
El MVP no tuvo activos, plantillas, sesión ni SensorThings; su acceso remoto al nodo era por consola, lo que A.6.3 retiró y ADR-0025 reemplaza por comandos cerrados. La consola de dispositivos del administrador del MVP aporta el patrón de cuenta regresiva y el rótulo «Nodo emulado» (única excepción de la regla 10). Nada del nodo del MVP se copia.

## 6. Riesgos
- **SD-14 frente a DLT-004.** SD-14 mantuvo retiradas FE-26, FE-62 y FE-89; DLT-004 las repuso en N4. Esta SPEC sigue a DLT-004; FE-62 se implementa como sesión acotada y no como «túnel» (ADR-0025, DPR-064), lo que conserva la razón del retiro.
- **CP-41 y CP-42 dependen de DLT-046 propuesto.** Si el tesista no lo acepta, quedan como pruebas del lote sin fila de 04-A.
- **Coordenadas del espacio.** Si `space` no las tiene, `Location` sale sin geometría; añadirlas es otro cambio.
- **Datos abiertos sin clave.** Expone la plataforma a tráfico anónimo; se mitiga con caché de 1 h, límite por IP, tope de 366 días por consulta y el interruptor `public_api` (ADR-0029). El contrato de FE-90 podría solaparse con SPEC-026 si ésta también lo define; manda esta SPEC.
- **Valores de las plantillas, k = 5, licencia, 30 min, 30 comandos:** [SUPUESTO], configurables.
