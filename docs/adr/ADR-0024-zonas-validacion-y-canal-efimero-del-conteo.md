---
status: "proposed"
date: 2026-11-28
decision-makers: arquitecto de Spazia
consulted: seguridad, dev-core, dev-edge, dev-infra, qa
informed: tesista
---

# ADR-0024 · Zonas por *Shadow* propio, validación por la ingesta y canal efímero con Paho y SigV4

Esta ADR registra cuatro decisiones que cierran las brechas de integración del conteo (LOTE-F4-07):
- P1: cómo viajan los polígonos al nodo.
- P2: de dónde sale el esquema de parámetros del agente.
- P3: cómo llegan los resultados de validación y la confianza.
- P4: con qué cliente y con qué permiso se abre el canal efímero de la vista instantánea.

Toca FE-66, FE-67, FE-69, FE-70, FE-103, RF-21, RF-28, D-07, D-27, INV-01, INV-02, INV-03, INV-06, INV-07, CFL-003, DLT-016, DLT-017 y DLT-037. Complementa ADR-0023 y la detalla SPEC-024 §7 («Cierre de brechas»).

No cambia el QUÉ, así que no lleva delta. Todos los cambios de contrato son aditivos: pasan la regla de compatibilidad.

## 1. Contexto

Con el código del lote ya escrito, la integración muestra cinco huecos.

1. **Polígonos.** Ningún contrato lleva los polígonos al nodo; solo viaja `vision.zones_version`. El nodo cuenta en una zona única (`all`), que no puede casar con el conteo manual por zona de FE-69.
2. **Esquema del agente.**
   - SPEC-024 §2.1 B pide `agent_params_schema` completo en un `state.v1` que no existe.
   - El contrato vigente (`shadow-reported.v1`) lleva solo `agent_params_schema_ref {version, sha256}` y dice que el esquema se guarda en `agent_release`.
   - Ni `agent_release` ni `AgentRelease` tienen dónde guardarlo.
3. **Resultados de validación.**
   - El tópico `tesis-spazia/{env}/v1/{node_id}/validation/{command_id}` (AsyncAPI 1.1.0) no tiene regla ni consumidor.
   - El cuerpo trae `node_id`, que la ingesta descarta (INV-06).
   - El peor caso admitido (720 muestras × 20 zonas, unos 677 KB, CALCULADO) excede los 128 KB de un mensaje MQTT (03 D-27 [VERIFICADO: R-469]).
4. **Confianza.** `occupancy.v1` no transporta la confianza del conteo, así que la deriva por confianza (R13) solo puede operar con la proporción `ok`.
5. **Canal efímero.**
   - SPEC-024 §2.1 F nombra el cliente CRT de AWS, que no está en las dependencias.
   - La política `aws_iot_policy.snapshot_viewer` usa el prefijo `snapview-`, mientras ADR-0023 y el código usan `snap-`.
   - Con SigV4 y un rol IAM, IoT Core autoriza por la política IAM del rol, no por una política IoT, y el rol de la instancia no tiene `iot:Connect`, `iot:Subscribe` ni `iot:Receive`.

Si no se decide, FE-66 y FE-69 por zona no se cumplen, la validación se pierde y la vista instantánea no conecta en la nube.

## 2. Opciones

### P1 · Polígonos hacia el nodo

| Opción | Descripción | Ventajas | Desventajas |
|---|---|---|---|
| A. No cambiar | Solo `zones_version`; el nodo cuenta en `all` | Nada que hacer | FE-66 y FE-69 por zona incumplidos |
| B. Polígonos dentro de `vision` (*Shadow* `config`) | Un campo más en `vision-config` | Un solo documento | El peor caso (20 zonas × 32 puntos con `zone_id`, 7 499 B en lista plana, CALCULADO) agota los 8 KB del *Shadow* que ya comparte toda la configuración |
| C. Orden `apply_zones` o *Job* | Polígonos en una orden (TTL) o en un documento de *Job* (32 KB) | Más espacio | Contradice CFL-003 (la configuración solo viaja por el *Shadow*); la orden se pierde con el nodo desconectado |
| D. *Shadow* con nombre `zones` | Documento propio `zone-set.v1` con lista plana de coordenadas | Cumple CFL-003; durable; presupuesto propio de 8 KB | Un tópico y un contrato más; margen de 693 B en el peor caso |

### P2 · Esquema de parámetros del agente

| Opción | Descripción | Ventajas | Desventajas |
|---|---|---|---|
| A. Esquema completo en el *Shadow* | Lo que decía SPEC-024 | Directo | Hasta 8 KB por sí solo: no cabe junto a lo reportado |
| B. Referencia en el *Shadow* y esquema en `agent_release` | Rige `shadow-reported.v1`; la versión del agente se registra con su esquema y su SHA-256 | Cabe; una sola copia por versión; auditable | Exige registrar el esquema con la versión del agente |
| C. Sin esquema del agente | Solo los rangos del contrato | Simple | Incumple FE-67 («validados por el esquema que publica el propio módulo») |

### P3 · Resultados de validación

| Opción | Descripción | Ventajas | Desventajas |
|---|---|---|---|
| A. Suscripción directa del núcleo al tópico `validation/{command_id}` | Cliente del núcleo durante la sesión | Sin regla nueva | Sesiones de hasta 3 600 s; sin durabilidad (INV-01); `node_id` del cuerpo (INV-06) |
| B. Ingesta básica con el tipo `validation`, en partes | Regla → cola → `IngestPipeline`, como el resto de mensajes del nodo | INV-01, INV-02 e INV-06 por construcción; cola local del nodo | Un esquema nuevo y una tabla de partes |
| C. Agregado único por sesión en el nodo | El nodo envía solo medias | Mensaje pequeño | Pierde las muestras que sostienen el error medio y la cobertura |

### P4 · Cliente del canal efímero

| Opción | Descripción | Ventajas | Desventajas |
|---|---|---|---|
| A. AWS CRT (SDK de dispositivo para Java) | Lo que nombraba la SPEC | Constructor SigV4 de serie | Binarios nativos por plataforma; otro camino para las pruebas locales |
| B. Eclipse Paho MQTT v5 + URL prefirmada con `http-auth-aws` | Java puro; el firmador es parte del SDK v2 que ya usa el núcleo | El mismo cliente contra IoT Core y contra un *broker* local; sin binarios nativos | La firma se arma en el núcleo, con una prueba propia |
| C. Suscripción permanente | Descartada en ADR-0023 (opción D) | — | Amplía la recepción a todos los nodos |

## 3. Decisión

Se eligen P1-D, P2-B, P3-B y P4-B. El criterio común: coherencia con CFL-003 y D-27, invariantes garantizados por construcción y cambios solo aditivos.

### P1 · *Shadow* con nombre `zones`
- **Contrato.** Nuevo `zone-set.v1` (`urn:spazia:schema:zone-set:1`).
  - Forma: `{schema: "zone-set/1", zones_version, image_width_px, zones: [{zone_id, name, polygon_px}]}`.
  - `polygon_px` es una lista plana de enteros: de 6 a 64 elementos, cada uno de 0 a 320.
  - Solo van las zonas activas, hasta 20.
  - Lo reportado es `{zones_version}`.
  - AsyncAPI `node-messaging` 1.2.0 gana los canales `…/shadow/name/zones/{update,update/delta,get/accepted}`.
- **Flujo en el núcleo.**
  1. `space` publica la versión.
  2. Emite `ZoneSetPublished`.
  3. `devices` escribe primero el *Shadow* `zones` y luego `config.vision.zones_version`.
- **Comprobación del 409.** El 409 de `createZoneVersion` usa el puerto `space.ZoneTargets`. Lo define `space` y lo implementa `devices`, así que la dependencia sigue siendo `devices → space`.
- **Nodo.**
  - Persiste el último conjunto válido; son números, no imágenes.
  - Cuenta con el conjunto de la versión pedida. Mientras no llega, usa el anterior y declara su versión.
  - Una sesión de validación con otro `zones_version` termina `failed`.

### P2 · Referencia en el *Shadow*, esquema en `agent_release`
- **Contrato y datos.**
  - `AgentRelease` (OpenAPI 1.12.0) gana `params_schema`, opcional y ≤ 8 KB, y `params_schema_sha256`, de solo lectura.
  - `agent_release` gana las mismas dos columnas, con `CHECK` de tamaño y de formato.
- **Hash.** SHA-256 del JSON compacto con claves ordenadas, en UTF-8. Es la forma de `schema_bytes` en el nodo, y un caso de prueba común la fija.
- **Validación en `NodeConfigController`.**
  1. Lee la referencia reportada.
  2. Resuelve el esquema por versión y exige que el hash coincida.
  3. Valida con `AgentParamsCheck`: 422 con el puntero del campo.
  - Si hay referencia pero no se resuelve, responde 409 (`code: agent_params_schema_unavailable`) sin publicar.
  - Sin referencia, solo valida `vision-config.v1`.

### P3 · Validación por la ingesta, en partes
- **Contrato.** Nuevo `validation.v1` (`urn:spazia:schema:validation:1`).
  - Es el sobre común más `command_id`, `session_id`, ventana, `zones_version`, `model`, `part` y `parts` (1 a 12) y `samples` (1 a 60).
  - Los ítems de `samples` se toman de `validation-result.v1`; no lleva `node_id`.
  - `reason` admite solo `on_demand` (respuesta a la orden, DLT-034) y `backfill` (parte enviada al vaciar la cola local).
  - Peor caso por parte: unos 57 KB (CALCULADO).
- **IoT y AsyncAPI.** La regla de ingesta admite el tipo `validation`. El canal `validationResult` de 1.1.0 queda obsoleto, sin borrarse.
- **`devices`.** El manejador del tipo comprueba que la orden sea un `run_validation_capture` de ese nodo. Publica `ValidationResultReceived` en la misma transacción.
- **`occupancy`.** Acumula en `validation_session_part`, con clave `(session_id, part)`. Cuando están todas las partes, calcula `auto_counts` y deja la sesión en `captured`.
- **Confianza.**
  - `occupancy.v1` gana `confidence` (0..1 o null) en cada conteo. Es la media de las puntuaciones aceptadas, y nula sin detecciones o con `skipped` o `error`; nunca 0 (INV-03).
  - `occupancy_count` gana la columna `confidence`.
  - `CountQualityJob` promedia solo los valores no nulos.

### P4 · Paho MQTT v5 sobre WSS con SigV4
- **Cliente.** `org.eclipse.paho.mqttv5.client`. La URL `wss://<endpoint>/mqtt` se prefirma con `AwsV4HttpSigner` (servicio `iotdevicegateway`, firma en la consulta) y las credenciales del rol de la instancia. `X-Amz-Security-Token` se añade después de firmar.
- **Selección.**
  - `spazia.devices.snapshot.channel` vale `memory` en `local` y `test`, y `mqtt` en `dev` y `prod`.
  - Con `prod` y `memory`, el núcleo no arranca.
- **Identificador.** `tesis-spazia-<env>-snap-<command_id>`.
- **Permiso.** Va en la política IAM del rol de la instancia:
  - Allow `iot:Connect` en `client/tesis-spazia-<env>-snap-*`.
  - Allow `iot:Subscribe` en `topicfilter/tesis-spazia/<env>/v1/*/snapshots/*`.
  - Allow `iot:Receive` en `topic/tesis-spazia/<env>/v1/*/snapshots/*`.
  - Deny `iot:Subscribe` en `topicfilter/*#*` y `topicfilter/*+*`.
  - Se retira `aws_iot_policy.snapshot_viewer`, que con SigV4 no se evalúa.

## 4. Consecuencias

- **Buenas.**
  - FE-66 y FE-69 cuentan por zona real.
  - FE-67 valida con el esquema exacto de cada versión del agente.
  - La validación hereda la durabilidad y la idempotencia de la ingesta.
  - PV-07 (g) se cumple con la política que de verdad se evalúa.
  - El mismo cliente MQTT se prueba contra un *broker* local.
- **Malas.**
  - Un contrato y un *Shadow* más en el nodo.
  - Margen de 693 B en el peor caso de zonas.
  - La política del nodo crece y está cerca del tope de 2 048 caracteres.
  - Hay que registrar el esquema al dar de alta cada versión del agente.
  - La firma SigV4 vive en el núcleo.
- **Obligaciones.**
  - Contratos (zone-set.v1, validation.v1, occupancy.v1, AsyncAPI 1.2.0, OpenAPI 1.12.0) y sus ejemplos.
  - Migraciones de `devices` y `occupancy`.
  - `infra/` (regla, política del nodo, IAM del rol, Mosquitto local).
  - `docs/architecture/` (`data-model.md`, `modules.md`, `sequences.md`).
  - SPEC-024 §7.
  - Páginas de módulo de `occupancy` y `devices`.

## 5. Mejor argumento en contra

«Un segundo *Shadow* y una ingesta en partes son más piezas que subir el límite: basta con meter los polígonos en `config` y enviar la validación en un mensaje.»

Respuesta:
- El límite de 8 KB por *Shadow* no lo fija Spazia.
- Juntar zonas y configuración hace que un espacio con muchas zonas impida cambiar cualquier otro parámetro.
- Un mensaje único de validación excede el tope de MQTT en el peor caso que admite el contrato.
- Las piezas nuevas reutilizan mecanismos existentes (*Shadow* con nombre, regla de ingesta, publicación persistente) y no añaden servicios ni costo.

Respuesta más débil: el margen de 693 B del peor caso. Por eso la sección 6 fija su condición.

## 6. Condición de cambio

La reabre el arquitecto en cada uno de estos casos:
- **Cuota del *Shadow*.** Si la cuota real de la cuenta es menor de 8 KB, o si una medición muestra que el documento con metadatos excede el límite: el conjunto se reparte en dos *Shadows* (`zones`, `zones-b`) sin cambiar `zone-set.v1`.
- **Política del nodo.** Si excede los 2 048 caracteres, la publicación se agrupa en `shadow/name/zones/*`.
- **Latencia de conexión.** Si el p95 de conexión por WSS supera 5 s en la nube (F4-08), se aplica la condición de ADR-0023: un grupo de clientes de vida ≤ 30 s.
- **CRT.** Si Paho deja de mantenerse o no admite un requisito de IoT Core, se vuelve a evaluar el CRT.

## 7. Verificación

- **Contratos.**
  - `python -X utf8 contracts/harness/run.py` en verde, sin hallazgos de compatibilidad.
  - El arnés comprueba que el peor caso de `zone-set.v1` sea ≤ 7 680 B.
  - CP-01 en verde.
- **Núcleo** (`./mvnw -B -ntp verify`).
  - Zonas y esquema del agente: `ZoneVersionIT`, `ZoneShadowIT`, `NodeConfigAgentParamsIT` (422 con puntero; 409 sin esquema resuelto).
  - Validación: `ValidationMessageHandlerIT` (duplicado = 1 fila; orden ajena rechazada) y `ValidationCampaignIT` (cobertura 2/3; parte repetida sin doble suma).
  - Calidad: `CountQualityJobIT` (confianza nula = «sin dato»).
  - Canal: `IotWebSocketUrlSignerTest` (reloj y credenciales fijos) y `MqttSnapshotChannelIT` con Mosquitto en contenedor (tópico exacto, QoS 0, cierre siempre, 0 bytes en registros).
- **Nodo.** `python -m pytest -q` en `edge/`: *Shadow* `zones`, partes de ≤ 60 muestras y `confidence`.
- **Nube.**
  - `tofu validate` por raíz.
  - Longitud de la política del nodo ≤ 2 048 (MEDIDO).
  - PV-07 (g) en F4-08: la suscripción a `…/+/telemetry` o a `…/snapshots/#` con las credenciales del rol se rechaza.
- **Evidencia prevista.** CP-22 ampliado local y nube; PV-07 (g); PV-14 (zonas y validación).
