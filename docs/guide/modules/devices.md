# Módulo `devices`

**Estado.** Implementado (LOTE-F1-04 y LOTE-F1-06; SPEC-006 R11 a R18, R25 a R28 y R45 a R47): ingesta, nodos y asignación, configuración por *Shadow*, órdenes, enlace y corte manual. En F3, reenvío de órdenes, mensajes de pantalla, alta guiada y alarma local (SPEC-017). En F4, modelos firmados (SPEC-023), consulta publicada para la API pública (SPEC-022) y conteo: vista instantánea, publicación de zonas y entrada de resultados de validación (SPEC-024).

## 1. Responsabilidad
Nodos, configuración, órdenes, eventos, vistas de la cámara, modelos y despliegues; concentra las tres vías hacia el nodo y la cuarentena de un nodo desbocado. Fuente: 06 §3, D-05, D-07, D-27. Qué no hace: no guarda lecturas ni conteos (los entrega a `telemetry` y `occupancy` por el puerto `NodeMessageHandler`), no lee tablas de otro módulo ni usa clases de `internal` ajenas.

## 2. API
Paquete raíz `pe.edu.pucp.tesis.spazia.devices`:
- `NodeMessageHandler` (puerto que implementan otros módulos, uno por `kind`), `NodeMessage` (mensaje ya validado, con el espacio resuelto en el servidor desde `node_assignment`, INV-06; incluye `live(ts)` de R15 y `tsSkewed(ts)` de X-01), `HandlerResult`, `RejectReason` (lista cerrada de R47) y `RejectedMessageException`.
- `ModelCatalog`: `nombre@versión` → `model_version_id`.
- `DeviceGateway`: puerto hacia AWS IoT (publicar órdenes, *Shadow* de configuración, activar y desactivar el certificado); lo cumple `AwsDeviceGateway` con el perfil de nube y `InMemoryDeviceGateway` en local y pruebas (decisión 10: sin `iot:Create*`, `Attach*` ni `Delete*`).
- Eventos `NodeQuarantined(nodeId, state, at)`, `NodeStatusChanged` (enlace) y `CommandCompleted` (orden terminada), persistidos con el registro de eventos de Modulith.

Dependencias permitidas: `shared`, `shared :: web`, `space`, `audit` y, desde F3, `scheduling` (CP-03).

**Consola (OpenAPI 1.4.0, SPEC-009).** `Node` suma `display_name` (columna nueva, nula), `queue_depth` (del último latido) y `quarantine_state`; `registerNode` y `updateNode` aceptan `display_name` (admin). `GET /nodes/{node_id}/heartbeats/series?metric&from&to` agrega una métrica en cubetas de 5 min (≤ 24 h), 1 h (≤ 7 d) o 6 h (≤ 30 d), con huecos de `mean` nulo y `n = 0`, ventana recortada a 30 días, 422 si `from ≥ to` y la misma autorización que `getNode` (operador ajeno: 404, INV-05). `listNodeEvents` acepta `kind`. `listNodes`, `getNode` y la serie llevan `ETag` y responden 304 con `If-None-Match`.

## 3. Flujo de un mensaje
`SqsNodeMessageSource` (ADR-0004: espera de 20 s, lotes de 10, visibilidad de 60 s, circuito de Resilience4j) → `IngestPipeline`:
1. Lee el JSON, quita los campos que agrega la regla y valida contra `contracts/schemas` (`schema_invalid`).
2. `RateGuard` cuenta el mensaje con el reloj de `received_at` en su propia transacción (la presencia no cuenta).
3. En una transacción: resuelve nodo y espacio (`unknown_node`, `unassigned_node`) y llama al manejador del `kind`.
4. Borra el mensaje de la cola solo tras confirmar (INV-01). Un rechazo se borra con su motivo; un error inesperado se reintenta hasta 5 recibos y pasa a la cola de fallidos (runbook `docs/runbooks/ingest-dlq-redrive.md`).

## 4. Cuarentena por tasa (INV-15, R46, decisión 12)
- Cuenta por segundo de `received_at` en `rate_bucket(node_msg, <node_id>/<epoch>)` (una fila por segundo; se borran las de más de 10 min): el orden de entrega de SQS estándar no la altera ni regala fichas. Del 6.º mensaje de un mismo segundo en adelante (más de 5 msg/s), el mensaje se descarta con `rate_limited`, el nodo pasa a `quarantined` y se publica `NodeQuarantined`. Sale solo tras 60 s sin exceso [SUPUESTO].
- Cubo `rate_bucket(node_burst, <node_id>)` de 500 fichas que se rellena a 50/s: se vacía con 100 msg/s durante 10 s. Entonces, si queda cupo en `rate_bucket(node_burst, fleet)` (1 corte por hora en la flota), el nodo pasa a `cut`, se llama a `DeviceGateway.deactivateCertificate` y se escribe 1 fila `node.cut` en `audit_log`; si no, solo queda en cuarentena. De `cut` se sale a mano (§5 y runbook `docs/runbooks/node-quarantine.md`).
- Una cola atrasada tras un corte llega con `received_at` del momento real de entrega, así que 600 mensajes a 4 msg/s no disparan nada.
- Parámetros `spazia.ingest.rate.*` (tasa por nodo, tasa y segundos de ráfaga, calma para salir).

## 5. Configuración, órdenes, enlace y corte manual
- **Configuración** (R27): `GET` y `PUT /api/v1/nodes/{node_id}/config` y su espejo `PUT /api/v1/spaces/{space_id}/nodes/{node_id}/config`. Se valida contra `node-config/2`, la versión debe ser la vigente más uno (409 si no), el documento no pasa de 8 KB (422) y se escribe en el *Shadow* deseado; responde 202 con `in_sync` falso hasta que el nodo reporte esa versión (por el *Shadow* o por `node.config_version` del latido). Cualquier mensaje que no sea de presencia refresca `last_seen_at` y devuelve el nodo a `online`.
- **Órdenes** (R25, INV-08): `POST` (global solo `admin`; espejo por espacio), `listCommands` y `getCommand`. Se validan con `command.v1` (UUIDv7); vigencia de 60 s (interactiva) o 300 s (mantenimiento). Sin acuse se reenvía hasta 3 veces con el mismo `command_id` (esperas de 5, 15 y 30 s); cada 5 s un barrido vence las expiradas con `FOR UPDATE SKIP LOCKED`. El estado nunca retrocede y un acuse tardío tras `expired` se ignora. Límites: 10 por minuto por persona y 30 por minuto por nodo (429 con `Retry-After`). Cada transición llega al panel como evento SSE `command` (`pg_notify`).
- **Enlace** (R26): cualquier latido pone el nodo en `online`; sin mensajes más de 660 s pasa a `offline` (barrido cada 30 s) y se publica `NodeStatusChanged` una sola vez por transición.
- **Latidos y eventos** (R28, OC-02): `listHeartbeats` y `listNodeEvents`, más recientes primero, con cursor `(ts, id)`. Se guardan en particiones de 90 días con purga de filas de más de 30 días; la consulta se limita a 30 días.
- **Corte y reactivación** (R42, INV-15): `POST /nodes/{node_id}/quarantine` y `/quarantine/release`, solo `admin` con TOTP reciente (`SessionAssurance` de `shared`, que implementa `identity`; en F1 equivale a `mfa_verified`). Cada acción deja fila en `audit_log` con la persona. Un nodo ya cortado o ya activo responde 409.
- **Autorización** (INV-05, DLT-036, DLT-037): en rutas espejo el `operator` no asignado al espacio recibe 403 y un nodo de otro espacio, 404; en rutas globales las lecturas del `operator` se acotan a sus espacios (404 fuera de ellos) y las escrituras son del `admin`.

## 6. Tablas
`node` (`presence_event`, `presence_at`, `quarantine_state`, `quarantined_at`, estado de enlace), `node_event`, `node_heartbeat`, `command`, `node_assignment` (lectura), `model_version` (lectura), `rate_bucket` (alcances `node_msg`, `node_burst`) y `event_publication` (registro de eventos de Modulith, en `shared`). Migraciones: `V1_04`, `V202611251200`, `V202611251300`, `V202611251400` (`display_name`), `shared/V202611251301` y, en F2 y F3, `V202611261100` (versión deseada), `V202611261340` (`display_message`), `V202611261345` (`node_onboarding`) y `V202611261410` (origen `system` de las órdenes). Detalle en `docs/architecture/data-model.md` §3.2 y §3.14.

## 7. Métricas
`ingest_messages_total{outcome}`, `ingest_duplicates_total`, `ingest_rejected_total{reason}`, `ingest_quarantined_nodes` y el estado del circuito. El registro lleva `msg_id` y `traceparent` en el MDC, sin datos personales.

## 8. Pruebas
`IngestPipelineTest` (INV-02, R18, R45, R47), `SqsIngestTest` (INV-01, R11, R14), `RateQuarantineTest` (INV-15, CP-39, R46), `NodeConfigApiTest` (R27), `NodeLifecycleApiTest` (R25, R26, corte manual con TOTP), `NodeListsApiTest` (cursor de latidos y eventos), `NodeConsoleApiTest` (serie de 30 d con huecos, alcance, `ETag`/304, filtro `kind`), `NodeAccessMatrixTest` (INV-05: rol × ruta espejo y global, 18 operaciones × 4 roles), `CommandStreamTest` (evento SSE `command`) y `ModuleBoundariesTest` (CP-03).

## 9. Decisiones
D-02, RNF-22; D-05, D-07, D-08, D-27; ADR-0004; DLT-016, DLT-020, DLT-028, DLT-036, DLT-037. Dibujo de las dependencias: `docs/architecture/c4-components.md`.

> Contrato 1.4.0 (a0e443c): se añadió la serie de latidos y el nombre del nodo a las respuestas; este módulo cambió en consecuencia (ver a0e443c). Sin cambio de reglas ni de invariantes.

## F2 · Cambios
`ThresholdCrossed` (nuevo evento): se publica una sola vez por mensaje y solo en vivo; alimenta a `alerting` (F-02, INV-11). La migración `V202611261100__node_desired_config_version.sql` añade `node.desired_config_version` (aditiva, nula): permite calcular `Node.config_sync` sin consultar el *Shadow* por nodo, que sigue siendo la fuente de la configuración. `DeviceGateway` añade la escritura condicionada por versión y `ShadowVersionConflictException` (409) cuando la versión del *Shadow* cambió.

Pregunta de defensa: **¿por qué guardar la versión deseada si ya existe el *Shadow*?** Para listar nodos sin una llamada a AWS por fila; el *Shadow* manda y la columna solo indica si hay desfase.

## F3 · Cambios (LOTE-F3-05, SPEC-017)
- **Reenvío manual** (DLT-016, INV-08): `POST .../commands/{command_id}/resend` (espejo por espacio y global del `admin`) publica la misma orden con el mismo `command_id`; tras 3 reenvíos, vencida o ya recibida responde 409. `markSent` no registra un cuarto reenvío.
- **Auditoría IoT** (FE-61, DLT-019): emitir y reenviar órdenes, crear y cancelar mensajes e iniciar altas escriben en `audit_log` (`command.issue`, `command.resend`, `node.onboarding`…); la API no edita ni borra y la base rechaza `UPDATE`/`DELETE`.
- **Mensajes de pantalla** (FE-117): `display-messages` del espacio; cada emisión es `display_message` con `ttl_s` = lo que falta hasta `ends_at` (≤ 1 h). El barrido de 5 s emite los programados y cierra los vencidos; cancelar uno activo emite `clear_display`. `CommandTaskHandler` atiende el tipo `COMMAND` del planificador (SPI de `scheduling`), idempotente por `task_run_id`.
- **Alta guiada** (FE-52, RNF-10): `node-onboardings` recorre `register → certificate → policy → assignment → first_publish` y la primera publicación (`LinkService`) la cierra y pasa el nodo a `active`; sin ella en 15 min queda `failed`. Puerto `NodeProvisioner`: en local `InMemoryNodeProvisioner`; en la nube `CloudNodeProvisioner` invoca a la función `tesis-spazia-<entorno>-node-provisioner` (IAM propia, ADR-0014 §8) y falla cerrado si esta no responde (SPEC-017 §4).
- **Configuración de fábrica**: `GET /nodes/{id}/config` de un nodo sin configuración escribe y devuelve la de fábrica (versión 1) en lugar de 404 (defecto QA de F2).
- **Alarma local por regla** (FE-100, F-02): API pública `LocalAlarms` (`raise` emite `display_message` y, si se pide, `play_sound`; `clear` emite `clear_display`), con origen `system` y `origin_id` = `alert_id`, auditada e idempotente por episodio (`uq_command_system_origin`). La invoca `LocalAlarmListener` de `alerting` al abrir y cerrar la alerta según `alert_rule.local_alarm` (sin ciclo: `alerting` → `devices`).
- Dependencias: se suma `scheduling`. Pruebas: `DeviceOrdersApiTest`, `LocalAlarmsTest`.

Pregunta de defensa: **¿por qué el núcleo no firma el certificado en la nube?** Porque su rol no puede crear ni vincular en IoT (RNF-12, `IotLeastPrivilegeTest`); darle ese permiso ampliaría el daño de un núcleo comprometido a toda la flota.

## F4 · Modelos firmados (LOTE-F4-06, SPEC-023, ADR-0022)
- **Registro** (FE-64): `model-versions` y `agent-releases` generan el manifiesto canónico (JCS) con contador monótono por tipo y entregan una URL prefirmada de subida (15 min, SHA-256 obligatorio). El núcleo verifica tamaño y huella en el depósito y la firma Ed25519 solo con la clave pública. Aprobar es de `admin` con TOTP y exige artefacto y firma verificados y, en modelos, métricas (también `ck_model_version_approved`). No se retira una versión activa.
- **Firma**: fuera de la plataforma, `python scripts/sign-model.py --manifest <archivo> --key <clave privada>` sobre los bytes de `GET .../manifest`.
- **Despliegue** (FE-65): `model-deployments` (global de `admin` con TOTP; por espacio para `operator`, con todos los nodos de ese espacio) crea un *rollout*: un trabajo solo para el canario y, si queda sano, otro para el resto. Aborta si el canario falla o si falla el 10 % o más del resto. El documento lleva solo metadatos; *Jobs* prefirma la URL cuando el nodo lo pide. `rollback_model` usa el mismo camino.
- **Estados**: `JobStatusPoller` consulta *Jobs* cada 30 s solo con *rollouts* abiertos y cada 5 s cierra los despliegues con un `deploy_failed` ya ingerido. Al activar, la versión anterior del nodo pasa a `superseded` y se publica `ModelDeploymentFinished`. Otros módulos leen la versión activa por `ModelDeployments`.
- **Certificados** (SD-09): la tarea `cert_expiry` publica `CertificateExpiring` una vez por umbral (30, 7 y 1 días) y nodo.
- **Configuración** (`spazia.devices.models.*`): sin depósito rige el almacén en memoria y sin IoT, el doble de *Jobs*. En la nube hacen falta depósito, cuenta y rol de prefirmado; sin ellos no se crea ningún trabajo (503).
- **Actualización del agente** (FE-57, SPEC-023 R17 y R18): `GET|POST /api/v1/agent-deployments` ([`AgentDeploymentController`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/devices/internal/models/AgentDeploymentController.java)), solo `admin` y crear exige TOTP; solo una versión aprobada y firmada. `AgentDeploymentProgress` lanza un trabajo `update_agent` por etapa (la primera es el canario): cualquier falla en la primera aborta y, en las siguientes, aborta una proporción de fallas igual o mayor que el umbral configurado. Tablas `agent_deployment` y `agent_deployment_node` (`V202611281400`).
- **Métricas**: `spazia_model_rollouts_total{state}` y `spazia_model_deployments_total{status,result_code}`. **Pruebas**: `ModelLifecycleApiTest` (INV-12, CP-38), `CertExpiryHandlerTest`, `scripts/test_sign_model.py`.

Pregunta de defensa: **¿por qué la actualización del agente va por etapas?** Porque un agente defectuoso deja al nodo sin conteo ni telemetría; el canario limita el daño a un nodo y el umbral detiene el resto antes de propagar la falla.

Pregunta de defensa: **¿qué pasa si el núcleo queda comprometido?** No puede fabricar un artefacto aceptable: la clave privada nunca está en la plataforma y el nodo verifica la firma, el contador y la huella antes de instalar.

## F4 · API pública (LOTE-F4-05, SPEC-022)
`PublicNodeQuery.label(nodeId)` entrega solo la etiqueta visible de un nodo, nunca su identificador; `integration` la usa en el *webhook* de estado del nodo.

## F4 · Conteo: vista instantánea, zonas y validación (LOTE-F4-07, SPEC-024)
**Vista instantánea** (FE-103, INV-07, ADR-0023 y ADR-0024). El administrador, o el operador en sus espacios, pide una imagen puntual ya censurada en el nodo; el propósito `config` (calibrar zonas) es solo de `admin`.

```mermaid
sequenceDiagram
  participant U as Persona
  participant N as Núcleo
  participant B as IoT Core
  participant E as Nodo
  U->>N: POST snapshots (propósito y motivo)
  N->>N: conteo operativo (409) y cuota (429)
  N->>B: suscripción efímera MQTT 5, QoS 0
  N->>E: orden capture_snapshot (máx. 320 px)
  E-->>B: JPEG censurado o error
  B-->>N: respuesta (espera de 30 s)
  N-->>U: image/jpeg con no-store (o 409 / 504)
  N->>N: cierra el canal y audita, sin imagen
```

- Cuota por persona y espacio: 6 por hora móvil y 20 por día de America/Lima, contada bajo un bloqueo consultivo; un rechazo por nodo no operativo no la consume. Al llegar a la mitad se publica `SnapshotQuotaHalfReached`.
- `snapshot_request` registra la solicitud y su resultado; no tiene columna para la imagen. [`BinaryPayloadFilter`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/shared/logging/BinaryPayloadFilter.java) impide que la imagen llegue al registro.
- Canal: `spazia.devices.snapshot.channel` (`mqtt` o `memory`; `memory` está prohibido en `prod`). La conexión real usa una URL firmada con SigV4 sobre WebSocket.
- Conteo operativo (`CountingStatus`): nodo en línea, con cámara, no retirado, `vision.enabled` en el *Shadow* deseado y sin `vision_operational = false` informado por el agente.
- Compuerta de parámetros: la configuración de visión se valida contra el esquema que declara el `agent_release` indicado por versión y huella (409 si no se puede resolver, 422 si no cumple).

**Zonas** (DLT-017). [`ZoneShadowPublisher`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/devices/internal/zones/ZoneShadowPublisher.java) escucha `ZoneSetPublished` de `space`, escribe primero el *Shadow* con nombre `zones` y solo después anuncia `vision.zones_version` en la configuración; una versión antigua nunca pisa a una nueva.

**Validación.** El resultado llega por la ingesta con `kind = validation`. `ValidationMessageHandler` exige que la orden sea `run_validation_capture` de ese nodo y de esa sesión (si no, `schema_invalid`) y publica `ValidationResultReceived` dentro de la misma transacción; `occupancy` lo procesa antes de que el mensaje se borre de la cola.

**Puertos para `occupancy`** (RNF-22). `devices` es el único que lee y escribe sus tablas; lo que el conteo necesita lo pide por dos interfaces publicadas:
- [`ValidationNodes`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/devices/ValidationNodes.java) (`JdbcValidationNodes`): si el nodo tiene hoy una asignación vigente al espacio, su versión de modelo, la etiqueta `nombre@versión` del modelo y cuáles de unas órdenes terminaron sin resultado (`expired` o `failed`).
- [`NodeEventLog`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/devices/NodeEventLog.java) (`JdbcNodeEventLog`): inserta en `node_event` la señal `drift_suspected` con un `msg_id` propio, porque no llega del nodo. Exige una transacción en curso (`Propagation.MANDATORY`), de modo que el suceso y su causa se confirman juntos.

**Eventos nuevos:** `ValidationResultReceived` y `SnapshotQuotaHalfReached`. **API pública nueva:** `CountingStatus`, `InstantView`, `ValidationCommands`, `ValidationNodes`, `NodeEventLog` y `PublicNodeQuery`. **Tablas:** `snapshot_request`, `node.agent_params_schema`, `node.vision_operational` y el evento de nodo `drift_suspected` (migraciones `V202611281200__devices_f4` y `V202611281700__devices_agent_params`).

**Límites abiertos.** El recorrido con IoT Core y un nodo físico está [NO VERIFICADO]. Además, si el oyente de zonas falla o el proceso cae antes de completarlo, la publicación queda incompleta en `event_publication` y hoy nadie la reenvía: hay que volver a publicar las zonas.

## Preguntas de defensa · F4
1. **¿Cómo se sostiene que la plataforma no guarda imágenes?** La imagen pasa en memoria del cliente MQTT de esa solicitud a la respuesta HTTP; la tabla no tiene columna para ella y el registro la filtra. Ver [`SnapshotService`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/devices/internal/instant/SnapshotService.java) y [`SnapshotLogSweepIT`](../../../backend/src/test/java/pe/edu/pucp/tesis/spazia/devices/internal/instant/SnapshotLogSweepIT.java).
2. **¿Por qué un canal efímero y no subir la foto a un depósito?** Subirla la persistiría y exigiría un borrado verificable. El costo es que, sin respuesta en 30 s, no hay imagen que recuperar (ADR-0023). Ver [`MqttSnapshotChannel`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/devices/internal/instant/MqttSnapshotChannel.java).
3. **¿Cómo se evita que dos peticiones simultáneas superen la cuota?** Se cuenta y se registra bajo un bloqueo consultivo por persona y espacio. Ver [`SnapshotQuota`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/devices/internal/instant/SnapshotQuota.java) y [`SnapshotQuotaTest`](../../../backend/src/test/java/pe/edu/pucp/tesis/spazia/devices/internal/instant/SnapshotQuotaTest.java).
4. **¿Por qué las zonas van en un *Shadow* con nombre?** No caben con holgura en la configuración de 8 KB y deben estar disponibles para un nodo que se reconecta (ADR-0024). Ver [`ZoneShadowPublisher`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/devices/internal/zones/ZoneShadowPublisher.java) y [`ZoneShadowIT`](../../../backend/src/test/java/pe/edu/pucp/tesis/spazia/devices/internal/zones/ZoneShadowIT.java).
5. **¿Qué impide que un nodo envíe un resultado de validación ajeno?** El resultado debe corresponder a una orden propia de ese nodo y esa sesión; `occupancy` lo vuelve a comprobar con la sesión bloqueada. Ver [`ValidationMessageHandler`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/devices/internal/ValidationMessageHandler.java) y [`ValidationMessageHandlerIT`](../../../backend/src/test/java/pe/edu/pucp/tesis/spazia/devices/internal/ValidationMessageHandlerIT.java).
6. **¿Por qué `occupancy` no consulta directamente `node_assignment` o `command`?** La prueba de módulos no ve el SQL, así que un acceso directo rompería la propiedad de las tablas sin que nada fallara. Por eso esas lecturas y la escritura de `drift_suspected` pasan por puertos de `devices`. Ver [`ValidationNodes`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/devices/ValidationNodes.java) y [`NodeEventLog`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/devices/NodeEventLog.java).

## F4 · Lista de nodos a 1366 px (LOTE-F4-08)
En la interfaz ([`DevicesList.tsx`](../../../frontend/src/features/devices/DevicesList.tsx)) las columnas de la lista de nodos se ocultan según el ancho de la tarjeta (consultas de contenedor `@container`, `@lg`, `@2xl`, `@3xl`) y no según el de la ventana: en la vista de flota la lista comparte fila con otros módulos y a 1366 px no cabían las siete columnas (hallazgo bloqueante de la crítica de F4). Cuando se ocultan, el espacio y la insignia «Nodo emulado» (solo `admin`) pasan bajo el nombre; en la lista compacta junto a la ficha, «Última conexión» cede su ancho al nombre. Los encabezados y nombres no se parten en dos líneas. Sin cambios en el *backend* ni en el contrato.
