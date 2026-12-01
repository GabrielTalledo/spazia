# Módulo `devices`

**Estado.** Implementado (LOTE-F1-04 y LOTE-F1-06; SPEC-006 R11 a R18, R25 a R28 y R45 a R47): ingesta, nodos y asignación, configuración por *Shadow*, órdenes, enlace y corte manual. En F3, reenvío de órdenes, mensajes de pantalla, alta guiada y alarma local (SPEC-017). En F4, modelos firmados (SPEC-023), consulta publicada para la API pública (SPEC-022) y conteo: vista instantánea, publicación de zonas y entrada de resultados de validación (SPEC-024). En F5, la flota (SPEC-027, ADR-0028): baja y reasignación, rotación de certificados, despliegue del agente por etapas, salud, modos y cuarentena auditada (sección F5 al final).

## 1. Responsabilidad
Nodos, configuración, órdenes, eventos, vistas de la cámara, modelos y despliegues; concentra las tres vías hacia el nodo y la cuarentena de un nodo desbocado. Fuente: 06 §3, D-05, D-07, D-27. Qué no hace: no guarda lecturas ni conteos (los entrega a `telemetry` y `occupancy` por el puerto `NodeMessageHandler`), no lee tablas de otro módulo ni usa clases de `internal` ajenas.

## 2. API
Paquete raíz `pe.edu.pucp.tesis.spazia.devices`:
- `NodeMessageHandler` (puerto que implementan otros módulos, uno por `kind`), `NodeMessage` (mensaje ya validado, con el espacio resuelto en el servidor desde `node_assignment`, INV-06; incluye `live(ts)` de R15 y `tsSkewed(ts)` de X-01), `HandlerResult`, `RejectReason` (lista cerrada de R47) y `RejectedMessageException`.
- `ModelCatalog`: `nombre@versión` → `model_version_id`.
- `DeviceGateway`: puerto hacia AWS IoT (publicar órdenes, *Shadow* de configuración, activar y desactivar el certificado); lo cumple `AwsDeviceGateway` con el perfil de nube y `InMemoryDeviceGateway` en local y pruebas (decisión 10: sin `iot:Create*`, `Attach*` ni `Delete*`).
- Eventos `NodeQuarantined(nodeId, state, at)`, `NodeStatusChanged` (enlace) y `CommandCompleted` (orden terminada), persistidos con el registro de eventos de Modulith.

Dependencias permitidas: `shared`, `shared :: web`, `space`, `audit` y, desde F3, `scheduling`; desde CAMBIO-018, `shared :: metrics`, para aportar los nodos en línea y totales a la salud de la plataforma con `FleetPlatformSignals` (CP-03).

Interfaz con nombre `devices :: api` (F5): `FleetHealth`, `NodeModes`, `MaintenanceCommands` y `DisplayMessages`; `assistant` declara `devices :: api` para emitir por `DisplayMessages` el mensaje de pantalla confirmado (LOTE-F5-05).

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
`ingest_messages_total{outcome}`, `ingest_duplicates_total`, `ingest_rejected_total{reason}`, `ingest_quarantined_nodes` y el estado del circuito. Además, `QuarantineMetric` publica cada minuto en CloudWatch `Spazia/Core` la métrica `QuarantinedNodes` (nodos en cuarentena o cortados), que dispara la alarma `node-quarantine` (CP-39). El registro lleva `msg_id` y `traceparent` en el MDC, sin datos personales.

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

## F5 · Flota: baja, certificados, despliegue por etapas, salud, modos y cuarentena (LOTE-F5-04, SPEC-027, ADR-0028)
**Qué agrega.** La administración de la flota a lo largo de su vida: dar de baja y reasignar nodos (FE-53), vigilar la vigencia de los certificados y rotarlos sin corte (FE-54), actualizar el agente del nodo por etapas con promoción y aborto (FE-57), resumir la salud de la flota (FE-60), cambiar el modo de operación por nodo o por espacio (FE-59) y completar los huecos de la cuarentena (CP-39). **Por qué:** una flota de nodos sin acceso físico frecuente debe poder renovarse, actualizarse y retirarse a distancia sin que ningún paso deje al nodo sin publicar (INV-12) ni con credenciales vigentes que ya no le corresponden (RG-07).

| Funcionalidad | Paquete (`devices/internal/`) | Rutas (`/api/v1/`) | Requisitos |
|---|---|---|---|
| Baja y reasignación | `fleet/` (`NodeDecommissionService`, `NodeCertificateRevocation`), `NodeDecommissionController` | `POST nodes/{node_id}/decommission` (TOTP) | R1 a R3 |
| Vigencia y rotación | `certs/` (`RotationService`, `CsrMessageHandler`, `CsrValidator`, `CertificateRetirement`, `RotationWatch`, `CertExpiryHandler`) | `GET fleet/certificates`, `GET nodes/{node_id}/certificate(s)`, `POST nodes/{node_id}/certificate/rotate`, `GET nodes/{node_id}/certificate-rotations/{rotation_id}` | R4 a R7 |
| Despliegue del agente por etapas | `models/` (`AgentDeploymentService`, `AgentDeploymentProgress`, `AgentDeploymentController`, `JobsGateway`) | `POST agent-deployments`, `GET agent-deployments/{id}`, `POST …/{id}/promote`, `POST …/{id}/abort` | R8 a R12 |
| Salud de la flota | `health/` (`FleetHealthQuery`, `FleetHealthController`) | `GET fleet/health` | R13 |
| Modos y perfiles | `modes/` (`ModeService`, `ModeProfiles`, `ModeShadow`, `ModeController`), `NodeCommandIssuer` | `PUT nodes/{node_id}/mode`, `PUT spaces/{space_id}/mode`, `GET node-mode-profiles`, `PUT node-mode-profiles/{mode}` | R14 a R16 |
| Cuarentena auditada | `quarantine/QuarantineLedger`, `QuarantineController` | `POST nodes/{node_id}/quarantine`, `POST …/quarantine/release` | R17, CP-39 |

La tabla muestra que cada funcionalidad vive en un subpaquete interno propio y solo expone rutas HTTP y eventos, de modo que los demás módulos no dependen de su implementación.

**Eventos nuevos** (paquete raíz, registro de eventos de Modulith): `NodeDecommissioned`, `CertificateRotated`, `CertificateRotationFailed`, `AgentDeploymentAborted`, `NodeModeChanged` y `NodeQuarantineChanged`. **Tablas que usa:** `node`, `node_assignment`, `node_certificate`, `certificate_rotation`, `agent_release`, `agent_deployment`, `agent_deployment_stage`, `agent_deployment_node` y `node_mode_profile` (creadas en `devices/V202611291030__devices_f5`). **Migraciones del lote:** `devices/V202611291430__devices_fleet` (fecha de baja exigida en ambos sentidos, DPR-082; motivo de baja de hasta 300 caracteres; retiro del estado `deploying`; versión de perfil ≥ 1) y `shared/V202611292130__shared_fleet_write_scope` (alcance `fleet_write` del límite de escrituras).

### Baja y reasignación (FE-53)
La baja es una intención expresa del `admin`, con confirmación y TOTP, y por eso revoca de inmediato: el núcleo pasa todos los certificados no revocados a `REVOKED` con `UpdateCertificate`, pide al aprovisionador la acción `detach` (separar política y principal de la cosa, ADR-0028), cierra la asignación vigente y cancela los Jobs abiertos del nodo. El nodo queda `retired`, sale del cálculo de salud y sus mensajes posteriores se descartan con el motivo `retired` (R2). Reasignar un nodo activo cierra la asignación anterior con su `valid_to`, de modo que las lecturas antiguas siguen perteneciendo al espacio anterior (INV-06); reasignar uno retirado responde 409 `node_retired`.

### Vigencia y rotación de certificados (FE-54, ADR-0028)
```mermaid
sequenceDiagram
  participant A as admin o tarea cert_expiry
  participant N as núcleo (certs)
  participant P as aprovisionador
  participant E as nodo
  A->>N: rotar (TOTP o 14 días o menos)
  N->>E: Job cert-rotation-job.v1
  E->>E: genera par de claves y CSR (CN = node_id)
  E->>N: mensaje csr
  N->>P: rotate_issue (CreateCertificateFromCsr)
  P-->>N: certificado y not_after
  N->>E: cert/issued
  E->>E: conecta con el nuevo (plazo 60 s)
  E->>N: certificate_rotated
  N->>N: revoca el anterior (rotated)
```
La tarea `cert_expiry` avisa a los `admin` a 30, 7 y 1 días, una sola vez por certificado y umbral (`notice_days_sent`); tras rotar, los umbrales se cuentan para el certificado nuevo (R4). La rotación se crea a pedido (TOTP) o sola con 14 días o menos [SUPUESTO de SPEC-027]. El invariante central es el orden: **el certificado anterior se revoca solo después de que el nodo informa que conectó con el nuevo** (R5). Si el nodo no logra conectar en el plazo, vuelve al anterior, sigue publicando y el Job queda fallido con `connect_failed`; el núcleo revoca el nuevo y marca la rotación `failed` (R6). La clave privada nunca sale del nodo (R7, INV-12): el nodo envía solo el CSR, el aprovisionador firma y el núcleo solo usa `iot:UpdateCertificate` y lecturas (mínimo privilegio, ADR-0028). El lado del nodo se describe en [`edge.md`](../edge.md) §11.

### Despliegue del agente por etapas (FE-57, D-07)
```mermaid
stateDiagram-v2
  [*] --> etapa1: crear (TOTP)
  etapa1 --> etapa2: termina bien y promoción automática
  etapa1 --> awaiting_promotion: promoción manual
  awaiting_promotion --> etapa2: promote
  etapa2 --> completed
  etapa1 --> aborted: fallas de 10 % o más, o abort
  awaiting_promotion --> aborted: abort
  etapa2 --> aborted: fallas de 10 % o más, o abort
```
La etapa 1 va al grupo de prueba (`canary`); la siguiente se promueve solo si la anterior terminó sin superar el umbral (R8). El aborto es doble: `abortConfig` de AWS IoT Jobs con `thresholdPercentage = 10` y una comprobación propia del núcleo (fallas × 100 ≥ umbral × total), que cuenta como falla `failed`, `rejected`, `expired` y `rolled_back`; al abortar cancela los Jobs abiertos y publica `AgentDeploymentAborted` (R9). Con promoción `manual`, el despliegue espera en `awaiting_promotion`; un `admin` puede abortar en cualquier momento con motivo `manual` (R11; también si un Job se cancela fuera de la plataforma, DPR-092). Los estados de Jobs se traducen al vocabulario de D-07: `QUEUED` → `sent`, `IN_PROGRESS` → `executing`, `TIMED_OUT` → `expired`, entre otros (R12). La base conserva `rolled_back`, pero la API lo muestra como `failed` porque el enumerado del contrato no lo incluye (DPR-086). Al abortar, las etapas que aún no empezaron se cierran sin fingir una fecha de inicio (DPR-093); esa corrección y sus pruebas del aborto en la etapa 1 están en curso [NO VERIFICADO]. En el nodo, dos directorios de versión permiten volver a la anterior con `deploy_failed` (R10, [`edge.md`](../edge.md) §11).

### Salud de la flota (FE-60)
`FleetHealthQuery` devuelve conteos exactos de nodos en línea, fuera de línea, con alarma (`degraded`: alarma local sin despejar, DPR-090), con versión del agente desactualizada, con certificado por vencer y en cuarentena; los nodos retirados no cuentan. Un `operator` ve solo sus espacios (INV-05).

### Modos y perfiles (FE-59, D-28, D-06)
Los modos son `NORMAL`, `EVENT` y `MAINTENANCE` (`devices.api.NodeModes`; se retiró `ENERGY_SAVING`, que divergía de la especificación y de `ck_node_mode`, DPR-090). Cada modo tiene un perfil versionado en `node_mode_profile` (intervalos de lectura, latido y pantalla). Cambiar el modo escribe `mode` y `mode_profile` en la *Shadow* `config` (`node-config.v2`, campo `desired`), emite la orden interactiva `set_mode` (60 s, por `NodeCommandIssuer`) y publica `NodeModeChanged` (R14). El cambio por espacio alcanza a todos sus nodos activos salvo los que tienen un modo propio fijado después (R16). Responde 409 con `node_retired`, `node_quarantined` o `version_conflict` (concurrencia optimista del perfil).

### Cuarentena auditada (CP-39, INV-15)
`QuarantineLedger` registra en `audit` la entrada y la salida de cuarentena con actor (sistema o `admin`) y motivo, publica `NodeQuarantineChanged` y alimenta la métrica `devices.quarantine.active`, que dispara la alarma de CloudWatch (R17). La alarma real se verifica en la nube en LOTE-F5-08 [NO VERIFICADO].

### Límite de escrituras (DLT-028)
Las escrituras de flota admiten 30 por minuto por persona: `WriteRateLimit` usa `RateBuckets` (alcance `fleet_write`), como `CommandController`, y responde 429 `application/problem+json` con `Retry-After`. Se aplica después de la autorización en modos, perfiles, `promote` y `abort` (DPR-092) y, por DPR-093, también en la baja, la rotación y la creación del despliegue [NO VERIFICADO hasta cerrar la corrección en curso].

### Decisiones
- La baja revoca de inmediato y la rotación nunca antes de la confirmación del nodo: la primera es intención expresa con TOTP; la segunda no puede dejar al nodo sin credencial válida. Alternativa descartada: revocar el anterior al emitir el nuevo.
- CSR en el nodo y firma en el aprovisionador (ADR-0028), en lugar de generar la clave en la nube o con `CreateKeysAndCertificate`: la clave privada no viaja y el núcleo no necesita permisos de creación.
- Aborto doble (AWS y núcleo): `abortConfig` no ve `rolled_back` ni los rechazos de esquema; la comprobación propia sí.

### Pruebas
Núcleo: [`NodeDecommissionTest`](../../../backend/src/test/java/pe/edu/pucp/tesis/spazia/devices/internal/NodeDecommissionTest.java), [`CertificateRotationTest`](../../../backend/src/test/java/pe/edu/pucp/tesis/spazia/devices/internal/certs/CertificateRotationTest.java), [`AgentStagedDeploymentTest`](../../../backend/src/test/java/pe/edu/pucp/tesis/spazia/devices/internal/models/AgentStagedDeploymentTest.java), [`FleetHealthTest`](../../../backend/src/test/java/pe/edu/pucp/tesis/spazia/devices/internal/health/FleetHealthTest.java), [`NodeModeTest`](../../../backend/src/test/java/pe/edu/pucp/tesis/spazia/devices/internal/modes/NodeModeTest.java), [`QuarantineLedgerTest`](../../../backend/src/test/java/pe/edu/pucp/tesis/spazia/devices/internal/QuarantineLedgerTest.java) y [`FleetWriteLimitTest`](../../../backend/src/test/java/pe/edu/pucp/tesis/spazia/devices/internal/FleetWriteLimitTest.java), con los dobles `IngestDouble` y `JobsDouble`. Nodo: `edge/tests/test_cert_rotation.py`, `test_deploy_agent_rollback.py` y `test_modes.py`. Web: `frontend/e2e/fleet-f5.spec.ts` y `src/features/devices/fleetF5.test.ts`. Los escenarios protegidos de FE-53, FE-54 y FE-57 forman parte de la aceptación del lote. Aceptación del 2026-11-29 (MEDIDO): núcleo con 447 pruebas sin fallas; nodo con 295 aprobadas y 1 omitida (permisos 0600, solo POSIX); web con 325 pruebas; FE-53 en verde; FE-57 con una falla del aborto manual antes de la etapa 2 (DPR-093, en corrección); FE-54 sin verificar de punta a punta por datos del arnés. La nube (Jobs reales, rotación real, alarma de CloudWatch) queda para LOTE-F5-08 [NO VERIFICADO].

**Web.** `/admin/fleet` (salud, vigencias y rotación con segundo factor, modos por espacio y nodo con perfiles) y `/admin/nodes` (baja y reasignación con confirmación, despliegue por etapas con avance, paso manual y detención) en `frontend/src/features/devices/` (`FleetHealthPanel`, `CertificatesPanel`, `RotationProgress`, `DeploymentDetail`, `ModesBoard`, `ModeProfiles`, `NodeMode`); `ApplyBanner`, `useApplyTracker`, `profileModel` y `ModesBoard` se adaptaron del frontend del prototipo y constan en el registro de importados.

## Preguntas de defensa · F5-04
1. **¿Cómo se garantiza que una rotación no deja al nodo sin conexión?** El certificado anterior se revoca solo cuando el nodo informa `certificate_rotated` tras conectar con el nuevo; si falla, el nodo vuelve al anterior y el núcleo revoca el nuevo. Ver [`RotationService`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/devices/internal/certs/RotationService.java) y [`CertificateRotationTest`](../../../backend/src/test/java/pe/edu/pucp/tesis/spazia/devices/internal/certs/CertificateRotationTest.java).
2. **¿Por qué la clave privada no puede filtrarse por la plataforma?** Nunca existe fuera del nodo: este genera el par y envía solo el CSR, que el núcleo valida (CN igual al `node_id`) antes de pedir la firma. Ver [`CsrValidator`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/devices/internal/certs/CsrValidator.java) y `edge/tests/test_cert_rotation.py`.
3. **¿Qué pasa si la nueva versión del agente falla en una parte de la flota?** Con 10 % o más de fallas en una etapa, el despliegue se aborta, se cancelan los Jobs abiertos y no se promueve; cada nodo afectado vuelve a su versión anterior. Ver [`AgentDeploymentProgress`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/devices/internal/models/AgentDeploymentProgress.java) y [`AgentStagedDeploymentTest`](../../../backend/src/test/java/pe/edu/pucp/tesis/spazia/devices/internal/models/AgentStagedDeploymentTest.java).
4. **¿Un nodo dado de baja puede seguir enviando datos?** No: sus certificados quedan `REVOKED`, se separa de su política y la ingesta descarta lo que aún llegue con el motivo `retired`. Ver [`NodeDecommissionService`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/devices/internal/fleet/NodeDecommissionService.java) y [`NodeDecommissionTest`](../../../backend/src/test/java/pe/edu/pucp/tesis/spazia/devices/internal/NodeDecommissionTest.java).
5. **¿Cómo cambia de modo un nodo que no está conectado en ese momento?** El modo y su perfil quedan en la *Shadow* deseada; al reconectar, el nodo los lee, aplica solo lo de sus propios temas e informa el modo en la *Shadow* reportada. Ver [`ModeService`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/devices/internal/modes/ModeService.java) y [`NodeModeTest`](../../../backend/src/test/java/pe/edu/pucp/tesis/spazia/devices/internal/modes/NodeModeTest.java).

## F5 · Diagnósticos de la sesión de mantenimiento (LOTE-F5-07, SPEC-030 R9 a R11, ADR-0025)
`devices.api.MaintenanceCommands` (implementado en [`MaintenanceCommandService`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/devices/internal/maintenance/MaintenanceCommandService.java)) es el único camino de `operations` hacia el nodo: `send(...)` recibe la sesión y su vencimiento, y `list(sessionId)` devuelve sus órdenes. Admite solo la lista cerrada del catálogo con claves exactas: `restart_service` sale con `service="agent"` (A8) y `diag_sensor_read` solo acepta variables ambientales (cámara u ocupación → 400, A11). Nodo retirado o sin conexión → 409 (`node_retired`, `node_offline`).
La clase `diagnostic` (migración `V202611292311__devices_command_diagnostic.sql`, que amplía `ck_command_class`) vale 60 s y admite un reenvío. El `result` del acuse se guarda solo si la orden terminó bien, el tipo coincide y mide ≤ 8 KiB como `jsonb::text`, medido en el mismo `UPDATE`; un resultado que no cumple no anula el acuse. El nodo rechaza con `failed` y `session_invalid` o `wrong_target` (A6, A7). Prueba: `MaintenanceSessionIT` (en `operations`).

Decisión: el núcleo no confía en el tamaño que declara el nodo; lo mide la base al guardar (R11, INV-07).

## F5 · Cimientos (LOTE-F5-01)
La migración [`V202611291030`](../../../backend/src/main/resources/db/migration/devices/V202611291030__devices_f5.sql) añade baja, modo y grupo de despliegue al nodo, y los certificados por nodo (se guarda el identificador, nunca la clave). El lote publica [`FleetHealth`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/devices/api/FleetHealth.java), [`NodeModes`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/devices/api/NodeModes.java) y [`MaintenanceCommands`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/devices/api/MaintenanceCommands.java) para que otros módulos usen la flota sin acceder a sus tablas (CP-03).

## CAMBIO-019 · Directorio público de nodos
- **Qué hace y por qué.** [`PublicNodeDirectory`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/devices/PublicNodeDirectory.java) es el puerto con el que `integration` obtiene los nodos asignados hoy a unos espacios para publicarlos como `Things` de SensorThings, sin leer las tablas de `devices` (frontera de módulos).
- **Datos que salen.** Identificador público opaco, identificador del espacio y número correlativo desde 1 en orden de espacio (hay un nodo por espacio, D-04). Nunca el identificador, el nombre ni el certificado del dispositivo. El número puede cambiar si cambia el conjunto de espacios consultado.
- **Tablas y eventos.** Solo lectura de la asignación vigente; sin migraciones ni eventos nuevos.

```mermaid
flowchart LR
  I[integration: StaController] -->|assigned: espacios del ámbito| P[PublicNodeDirectory] --> J[JdbcPublicNodeDirectory] --> N[(node_assignment vigente)]
```

Pregunta de defensa: **¿Por qué un puerto y no una consulta directa desde `integration`?** `devices` decide qué es publicable de un nodo y la verificación de módulos impide saltar esa frontera. Ver [`JdbcPublicNodeDirectory`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/devices/internal/JdbcPublicNodeDirectory.java) y [ADR-0031](../../adr/ADR-0031-sensorthings-por-nodos-en-ruta-de-la-api.md).
