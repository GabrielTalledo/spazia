# Módulo `integration`

**Estado.** API pública de solo lectura y webhooks firmados de F4 (LOTE-F4-05, SPEC-022). Datos abiertos públicos sin clave: LOTE-F5-03 (FE-90, ADR-0029, §8).

## 1. Responsabilidad
Abre los datos agregados de los espacios a sistemas de terceros por `/api/public/v1` con clave por cliente, y avisa de hechos del dominio por webhooks CloudEvents 1.0 firmados con HMAC-SHA256 (D-23, D-44). Qué no hace: no entrega filas crudas, personas ni identificadores de dispositivos, no escribe en otros módulos y no sigue redirecciones.

## 2. API
- REST pública (`X-Api-Key`, contrato `public-api` 1.1.1): `GET /api/public/v1/spaces`, `/spaces/{space_id}`, `/current` (ETag y 304), `/series`, `/occupancy/series`, `/availability`, `/events`. Cada respuesta autenticada lleva `RateLimit-Limit`, `RateLimit-Remaining`, `RateLimit-Reset` y `Cache-Control: no-store`.
- REST de administración (`admin`; alta y revocación de clientes y cambios de webhooks con segundo factor reciente): `GET|POST /api/v1/api-clients`, `POST /api/v1/api-clients/{id}/revoke`, `GET /api/v1/api-clients/{id}/usage`; `GET|POST /api/v1/spaces/{space_id}/webhooks`, `PATCH|DELETE …/{webhook_id}`, `POST …/rotate-secret`, `POST …/test` (5 por hora), `GET …/deliveries`, `POST …/deliveries/{id}/redeliver` (20 por hora; 409 si la original sigue en vuelo o el webhook no está activo). El borrado bloquea la fila del webhook (comprobación y borrado en una transacción). Un webhook en pausa o deshabilitado se borra con su cola, y pausarlo sin cambiar la dirección no consulta DNS.
- Publica el evento `shared.WebhookDisabled` (webhook deshabilitado tras 10 entregas muertas seguidas); `notification` lo escucha sin depender de este módulo y avisa en la plataforma a los administradores activos.
- No publica API para otros módulos. Dependencias permitidas: `shared` (y `shared :: web`), `space`, `audit`, `telemetry`, `occupancy`, `booking` (y `booking :: query`), `alerting`, `reporting` (y `reporting :: api` desde F5, para el puerto `OpenData`), `scheduling`, `devices`, `identity`.

## 3. Piezas
| Pieza | Qué hace |
|---|---|
| `ApiKeyAuthenticationFilter` | Clave en la consulta (400), clave ausente o inválida (401 idéntico), cuota por minuto compartida en `rate_bucket` (429 con `Retry-After`), alcance por `x-scopes` del contrato (403), operación no declarada, incluido `HEAD`, o espacio fuera del alcance (404 idéntico al inexistente), parámetros no declarados (400). Decide sobre la ruta decodificada por segmentos, la misma que enruta Spring; cada método de `PublicApiController` vuelve a exigir el cliente y su espacio. |
| `ApiKeys` | Clave `spz_<8>.<43>` de 32 B aleatorios; se guarda solo el prefijo y el SHA-256; comparación en tiempo constante. |
| `PublicApiController`, `PublicSeries` | Siete lecturas; series por hora o día local con huecos en nulo y `n = 0`; la consulta por hora parte de la hora que contiene a `from`; máximo 2000 puntos. |
| `PublicReadModel` | Adaptador sobre las consultas publicadas `PublicSpaceQuery` (space), `PublicReadingSeries` (telemetry), `PublicOccupancySeries` (occupancy) y `PublicNodeQuery` (devices); no lee tablas ajenas. |
| `WebhookController`, `WebhookStore` | Alta, edición, borrado, rotación, prueba, historial y reenvío; secreto AES-256-GCM (`SecretCipher`, KEK en SSM). |
| `WebhookOutbox`, `WebhookOutboxListener` | Sobre CloudEvents con `id` determinista por hecho de dominio; `ON CONFLICT` evita duplicados. |
| `WebhookDispatcher` | Aparta de una en una (`FOR UPDATE SKIP LOCKED`, solo de webhooks activos), firma, envía a la IP validada (`PinnedHttpsTransport`, plazo total por intento), espera 60 s, 300 s y 1800 s (± 10 %) y marca `dead` al cuarto fallo. Una falla interna (clave maestra o secreto ilegible) cuenta como intento y se registra como `connection`. |
| `WebhookPoller` | Dispara la pasada en un hilo propio (sin solaparse) para no ocupar el planificador común; al apagar termina el envío en curso y no toma otro. |
| `DestinationGuard` | Solo `https` en el puerto 443, sin credenciales en la URL; bloquea rangos privados, de enlace local, metadatos, CGNAT, documentación y multidifusión (IPv4 e IPv6, incluido `::/96`), al guardar y al enviar. |
| `IntegrationMaintenance` | Cada noche borra el uso por hora de más de 90 días. |

## 4. Tablas
`api_client`, `api_client_space`, `api_client_usage_hour` (uso por hora de Lima), `webhook`, `webhook_delivery` (`redelivery_of` es la marca de reenvío, sin clave foránea para sobrevivir a la purga de la original), `webhook_delivery_attempt`; usa `rate_bucket` (ámbitos `api_client` y `webhook_admin`, y desde F5 `ip` para los datos abiertos).

## 5. Eventos e invariantes
Consume `AlertChanged` (`opened` → `alert.opened`, `closed` → `alert.closed`), `ReportReady` (sin ruta de descarga), `TaskRunFinished` (solo con espacio) y `NodeStatusChanged` (con la etiqueta visible del nodo, nunca su UUID). Publica `WebhookDisabled` y pide auditoría de cada cambio administrativo sin la clave ni el secreto. Una clave solo lee lo que su alcance permite y ninguna ruta pública expone datos personales.

`TaskRunFinished` lo publica `scheduling` desde LOTE-F4-07, de modo que el *webhook* `task_run.finished` tiene productor desde ese lote.

```mermaid
flowchart LR
  E[Hecho de dominio] --> L[WebhookOutboxListener] --> O[(webhook_delivery)]
  O --> P[Pasada de envío] --> D[Firma HMAC y envío a IP validada]
  D -->|4 fallos| X[dead] -->|10 muertas seguidas| W[WebhookDisabled]
```

**Límite abierto.** Los oyentes persistidos (`@ApplicationModuleListener`) dejan su publicación en `event_publication` hasta completarla, pero el núcleo todavía no reenvía las publicaciones incompletas: no hay reenvío al arrancar ni tarea que las recorra. Si el proceso cae, o el oyente falla, entre la confirmación del hecho y su manejo, la entrega correspondiente no se encola. Lo que ya está en `webhook_delivery` sí se retoma: el límite está antes de la cola de salida. El comentario del oyente habla de reintento, pero ese reenvío aún no existe.

## 6. Pruebas
`IntegrationPrimitivesTest` (formato y hash de la clave, firma verificable y tabla anti-SSRF), `PublicApiFlowTest` (clave una sola vez, matriz de autenticación de CP-23, cuota y revocación, agregados sin datos personales), `WebhookFlowTest` (anti-SSRF al guardar, idempotencia, reintentos hasta `delivered`, redirección, DNS cambiado y reenvío con el mismo `event_id`), `PublicApiHardeningTest` (rutas codificadas y `HEAD`, serie horaria, una sola conexión, purga), `WebhookHardeningTest` (pausa y borrado, apartado de una en una, falla interna, doble reenvío, destinos IPv6), `PinnedHttpsTransportTest` (plazo total, IPv6 literal y certificado), `WebhookPollerIsolationTest` (receptor lento sin detener otras tareas, apagado ordenado), `OpenDataPublicApiTest` (datos abiertos, §8), `ModuleBoundariesTest` (CP-03). Cliente de ejemplo y prueba de su verificador: `docs/examples/public-api-client/`.

## 7. Configuración
Claves en `application.yml` (`IntegrationSettings`): `spazia.integration.webhook.request-wait` (espera máxima de respuesta del receptor, 10 s), `backoff`, `jitter`, `max-attempts`, `disable-after-dead`, `poll-interval`, `signature-tolerance`, `secret-kek-parameter`, `dispatcher.enabled`, y `spazia.integration.public-api.default-quota-per-minute`, `usage-retention-days` (90) y `usage-purge-cron` (03:50 de Lima). En `prod`, sin `secret-kek-parameter` se lee `/tesis-spazia/prod/integration/webhook-kek`, que crea `infra/tofu/persistent/webhook_kek.tf` (aplicar `persistent` antes de crear el primer webhook); fuera de `prod` la clave es efímera. El contrato `public-api` se empaqueta en `contract/` y es la única fuente de los alcances.

## Preguntas de defensa
1. **¿Por qué la clave de la API se guarda como huella?** Es aleatoria, de 32 B, de modo que basta SHA-256; una fuga de la base no entrega claves utilizables. Ver [`ApiKeys`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/integration/internal/ApiKeys.java).
2. **¿Cómo verifica el receptor un *webhook*?** Con la firma HMAC-SHA256 del secreto compartido, una tolerancia de tiempo y el `id` determinista del sobre para descartar repetidos. Ver [`WebhookDispatcher`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/integration/internal/WebhookDispatcher.java) y el [cliente de ejemplo](../../examples/public-api-client/).
3. **¿Cómo se evita que un *webhook* alcance la red interna (SSRF)?** Se bloquean los rangos privados y de metadatos al guardar y al enviar, se envía a la IP ya validada y no se siguen redirecciones. Ver [`DestinationGuard`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/integration/internal/DestinationGuard.java) y [`PinnedHttpsTransport`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/integration/internal/PinnedHttpsTransport.java).
4. **¿Por qué `integration` no consulta las tablas ajenas?** Usa las consultas publicadas de cada módulo, que exponen solo lo publicable. Ver [`PublicReadModel`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/integration/internal/PublicReadModel.java) y [`PublicApiFlowTest`](../../../backend/src/test/java/pe/edu/pucp/tesis/spazia/integration/internal/PublicApiFlowTest.java).
5. **¿Qué garantía de entrega tienen los *webhooks*?** Hay reintentos desde que la entrega está en la cola de salida; antes de eso, una caída puede perderla porque las publicaciones incompletas no se reenvían (límite abierto). Ver [`WebhookOutboxListener`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/integration/internal/WebhookOutboxListener.java).

## 8. F5 · Datos abiertos públicos (LOTE-F5-03, FE-90, ADR-0029, DPR-089)
- **Rutas sin clave** (`public-api` 1.2.0, `security: []`): `GET /api/public/v1/open-data/datasets` (catálogo), `GET …/{slug}` (ficha con licencia CC-BY-4.0, sin identificadores) y `GET …/{slug}/rows` (filas con cursor y cabecera `Link rel="next"`). Las respuestas llevan `Cache-Control: public, max-age=3600`. Las filas salen en JSON o en CSV según `Accept` (RFC 4180, celdas suprimidas vacías); otro tipo responde 406, un rango mayor de 366 días responde 400 y un conjunto no publicado, 404.
- **Piezas.** `opendata/OpenDataPublicController` valida la consulta y pide los datos al puerto `reporting.api.OpenData`; `opendata/OpenDataRowsFormat` serializa. Las filas llegan ya suprimidas desde `reporting` (ver [`reporting.md`](reporting.md)), de modo que este módulo no decide qué se publica.
- **Exención y límite por IP.** `ApiKeyAuthenticationFilter` exime de la clave solo `/api/public/v1/open-data/**`, siempre detrás del interruptor `public_api` (apagado, 503), y aplica 60 consultas por minuto por IP (constante `OPEN_DATA_PER_MINUTE`) con el ámbito `ip` de `rate_bucket`; la consulta 61 de un mismo minuto responde 429 con `Retry-After`. La IP es la del socket, o la cabecera `CloudFront-Viewer-Address` solo si está activo el secreto de origen (`spazia.security.origin-secret-enabled`), porque sin él la cabecera sería falsificable. No requirió migración: el ámbito `ip` ya existía en `ck_rate_bucket_scope`.
- **Dependencia.** `integration/package-info.java` declara `reporting :: api` para usar el puerto; los límites de módulos (`ModuleBoundariesTest`) pasan.
- **Prueba.** [`OpenDataPublicApiTest`](../../../backend/src/test/java/pe/edu/pucp/tesis/spazia/integration/internal/opendata/OpenDataPublicApiTest.java): sin clave 200 con caché pública; ficha sin identificadores; fila de 3 personas suprimida en JSON y en CSV; cursor sin filas repetidas; 406, 400 y 404; 429 en la consulta 61 por IP.

```mermaid
flowchart LR
  C[Cliente sin clave] --> F{ApiKeyAuthenticationFilter}
  F -->|interruptor apagado| X[503]
  F -->|más de 60 por min e IP| T[429 + Retry-After]
  F --> O[OpenDataPublicController] --> P[reporting.api.OpenData] --> R[Filas ya suprimidas]
```

Preguntas de defensa de F5:
6. **¿Por qué los datos abiertos no piden clave?** El contrato 1.2.0 los declara públicos (`security: []`) para que cualquier ciudadano los reutilice; al no haber cliente, el abuso se contiene con el límite por IP y la caché pública de 1 h. Ver [`OpenDataPublicController`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/integration/internal/opendata/OpenDataPublicController.java).
7. **¿Por qué no se confía siempre en la cabecera del borde para la IP?** Un cliente podría enviarla falsificada y repartir sus consultas entre IP inventadas; solo se usa cuando el secreto de origen garantiza que la petición pasó por la CDN. Ver [`ApiKeyAuthenticationFilter`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/integration/internal/ApiKeyAuthenticationFilter.java).
8. **¿Puede la API pública entregar una celda pequeña?** No: `integration` solo recibe del puerto filas ya suprimidas por `reporting`, y la prueba comprueba la supresión en JSON y en CSV.

## 9. F5 · Fachada OGC SensorThings 1.1 (LOTE-F5-07, FE-89, ADR-0026, CP-41)
**Qué hace y por qué.** Ofrece los mismos datos de la API pública en el estándar OGC SensorThings 1.1, de solo lectura, para integradores que ya hablan ese estándar. No agrega datos que la API pública no exponga.

| Pieza | Qué hace |
|---|---|
| [`SensorThingsGate`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/integration/internal/sensorthings/SensorThingsGate.java) | Filtro de orden -110, antes de la cadena de seguridad y de la clave: interruptor `sensorthings_facade` apagado (por omisión) → 404 con cualquier método; encendido, todo método distinto de GET → 405 con `Allow: GET`. Cuenta `spazia_sensorthings_requests_total{status}` |
| [`SensorThingsController`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/integration/internal/sensorthings/SensorThingsController.java) | `GET /sensorthings/v1.1/**`: Things y Locations (espacio activo con datos públicos del ámbito), ObservedProperties y Sensors (variable del catálogo), Datastreams (espacio y variable, id `<space_id>~<variable>`), Observations (agregado horario); `$top`, `$skip`, `$count`, `$select`, `$expand` de un nivel, `$orderby` y `$filter` acotado sobre `phenomenonTime` (solo en la colección de Observations; en otro conjunto, 400), con `@iot.nextLink`. Solo enruta |
| [`SensorThingsQuery`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/integration/internal/sensorthings/SensorThingsQuery.java) | Valida el subconjunto OData; nunca arma SQL con la consulta |
| [`SensorThingsMapper`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/integration/internal/sensorthings/SensorThingsMapper.java) | Arma las entidades con enlaces absolutos (OGC 1.1) desde `spazia.integration.sensorthings.base-url` (por omisión, el origen de la interfaz) |
| [`SensorThingsRequest`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/integration/internal/sensorthings/SensorThingsRequest.java) | Estado de la petición: caché del ámbito, el catálogo, las fichas y las variables por espacio (una página con `$expand` no repite consultas), `$select`, `$expand` y paginación |

**Reuso.** La clave `X-Api-Key`, la cuota, los encabezados `RateLimit-*` y el alcance los aplica `ApiKeyAuthenticationFilter`, que ahora cubre `/sensorthings/**` con el contrato `sensorthings.openapi.yaml` cargado por `PublicScopes`. Las observaciones salen de `PublicSeries` con `step=hour`, así media, mínimo, máximo y n son los de `/series` (R15). Un id fuera del ámbito, de un espacio sin datos públicos o inexistente responde 404 igual (INV-05). Encender o apagar el interruptor lo audita `identity` (`identity.feature_switch_changed`, R16).

Decisión: el `$filter` sobre `phenomenonTime` (`ge`, `le`) se acota por el inicio de cada intervalo horario, y la ocupación lleva en `parameters` solo las claves que entrega su serie (DPR-100, A12); consultas fuera de ese subconjunto responden 400 «Esta consulta no está disponible en la fachada».
Decisión: la puerta va antes de la seguridad para que el 404 del interruptor apagado no revele si la clave es válida ni dependa del CSRF; alternativa descartada: resolverlo en el controlador, que respondería 401 o 403 antes que 404.

**Pruebas.** [`SensorThingsFacadeTest`](../../../backend/src/test/java/pe/edu/pucp/tesis/spazia/integration/internal/SensorThingsFacadeTest.java): apagado → 404 para GET y POST; encendido, escritura → 405 con `Allow: GET`, sin clave → 401, fuera de alcance y espacio sin datos públicos → 404, `$search` → 400; las observaciones de 24 h de temperatura y ocupación coinciden punto a punto con `/series` y `/occupancy/series`, y la paginación entrega `@iot.nextLink`.

**Pregunta de defensa.** **¿Cómo se garantiza que la fachada no filtra más que la API pública?** Usa la misma clave, alcance y lecturas (`PublicReadModel`, `PublicSeries`); no tiene consultas propias a tablas. Ver `SensorThingsFacadeTest`.

## 10. CAMBIO-019 · SensorThings por nodos (mejora 7)
- **Justificación.** Un tercero recorre los nodos como cosas observadoras mediante un estándar abierto, sin acuerdos a medida. Decisión y alternativas: [ADR-0031](../../adr/ADR-0031-sensorthings-por-nodos-en-ruta-de-la-api.md), que complementa [ADR-0026](../../adr/ADR-0026-fachada-sensorthings-solo-lectura.md).
- **Marcos y fuentes.** OGC SensorThings API 1.1, documento 18-088 (<https://www.ogc.org/standard/sensorthings/>; fecha de publicación [NO VERIFICADO]); ITU-T Y.4473 (08/2020) (<https://www.itu.int/ITU-T/recommendations/rec.aspx?rec=14375>).
- **Técnicas.** Fachada de solo lectura sobre las consultas de la API pública; identificador opaco; `$expand`, `$top`; clave de API con ámbito y cuota.
- **Indicadores.** Sin indicador IND-## asignado.
- **Reglas que protege.** `Thing` = nodo con asignación vigente («Nodo N» correlativo entre los espacios de la clave); nunca se publican identificador, nombre ni certificado del dispositivo. `Datastream` = agregado horario del espacio, enlazado a su nodo. Un espacio sin nodo figura en `Locations`, no en `Things`. `/sensorthings/v1.1` no cambia su modelo.
- **Configuración.** 1) El administrador activa «Acceso con SensorThings» (segundo factor). 2) Crea una clave con espacios y los alcances `space:read` y `aggregates:read`. 3) El cliente consulta `/api/sta/v1.1` con `X-Api-Key`. Prueba: `curl -H "X-Api-Key: <clave>" '<origen>/api/sta/v1.1/Things?$expand=Locations&$top=1'`. Apagado, 404; sin clave, 401; `POST`, 405.
- **Tablas y eventos.** Sin tablas ni eventos nuevos; la asignación de nodos se lee por [`PublicNodeDirectory`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/devices/PublicNodeDirectory.java).
- **Pendiente.** Documento raíz en el contrato; cortafuegos web sin regla estricta para `/api/sta/*` (DPR-130); conformidad OGC y nube [NO VERIFICADO].

```mermaid
flowchart LR
  C[Cliente con X-Api-Key] --> F{Filtros: interruptor, clave, ámbito, cuota}
  F --> S[StaController] --> E[Motor SensorThings] --> P[Consultas de la API pública]
  S --> D[devices.PublicNodeDirectory]
```

## 11. CAMBIO-019 · Entregas de webhooks (mejora 6)
- **Justificación.** Quien integra necesita saber si cada aviso llegó, por qué falló y volver a enviarlo.
- **Marcos y fuentes.** Standard Webhooks (<https://github.com/standard-webhooks/standard-webhooks/blob/main/spec/standard-webhooks.md>; versión [NO VERIFICADO]); Stripe (<https://docs.stripe.com/webhooks>); GitHub (<https://docs.github.com/en/webhooks/using-webhooks/validating-webhook-deliveries>).
- **Técnicas.** Cola de salida persistente (`webhook_delivery`, `webhook_delivery_attempt`), reintentos con espera creciente, cuerpo CloudEvents, firma HMAC-SHA256.
- **Indicadores.** Sin indicador IND-## asignado.
- **Flujo de uso.** Abrir un webhook activo, enviar la comprobación (`webhook.ping` firmado, 5 por hora), revisar en «Entregas» evento, estado, intentos, código HTTP, duración (`last_duration_ms`) y fecha, y usar «Reenviar» en entregas terminadas (20 por hora, auditado). Sin configuración nueva; destino HTTPS por el puerto 443. No se guardan cuerpo ni cabeceras de la respuesta.
- **Firma (sin cambios).** `Webhook-Id`, `Webhook-Timestamp` y `Webhook-Signature = "v1," + base64(HMAC-SHA256(secreto en UTF-8, timestamp + "." + cuerpo))`.

| Aspecto | Standard Webhooks | Esta plataforma |
|---|---|---|
| Contenido firmado | `id.timestamp.cuerpo` | `timestamp.cuerpo` (el identificador no entra) |
| Clave | secreto `whsec_` decodificado de base64 | bytes UTF-8 del secreto |
| Firmas por mensaje | admite varias | una |
| Reenvío | conserva `webhook-id` | nuevo `Webhook-Id`; conserva `event_id` en el cuerpo |

Por estas diferencias, una biblioteca de Standard Webhooks no verifica la firma: el receptor debe aplicar la fórmula anterior y deduplicar con `event_id`.

```mermaid
flowchart LR
  E[Evento] --> O[(webhook_delivery)] --> X[Envío firmado] --> R[Receptor HTTPS]
  X --> A[(webhook_delivery_attempt)] --> V[Vista Entregas]
  V -->|Reenviar| O
```

Preguntas de defensa de CAMBIO-019:
9. **¿Por qué una segunda ruta SensorThings y no cambiar la primera?** Cambiar el significado de `Thing` rompería a sus consumidores y su contrato; la ruta nueva es aditiva y comparte clave, cuota e interruptor. Ver [`StaController`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/integration/internal/sta/StaController.java).
10. **¿Qué impide identificar el dispositivo desde la API?** El directorio entrega solo un identificador opaco, el espacio y un número. Es un resumen sin clave secreta, así que no oculta la relación a quien ya conozca el identificador interno. Ver [`JdbcPublicNodeDirectory`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/devices/internal/JdbcPublicNodeDirectory.java).
11. **¿La firma cumple Standard Webhooks?** No: usa HMAC-SHA256 con marca de tiempo, pero no firma el identificador ni usa su formato de clave; la diferencia está documentada y se mantiene para no romper receptores. Ver [`WebhookStore`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/integration/internal/WebhookStore.java) y [`WebhookFlowTest`](../../../backend/src/test/java/pe/edu/pucp/tesis/spazia/integration/internal/WebhookFlowTest.java).
