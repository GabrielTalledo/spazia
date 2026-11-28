# Módulo `integration`

**Estado.** API pública de solo lectura y webhooks firmados de F4 (LOTE-F4-05, SPEC-022).

## 1. Responsabilidad
Abre los datos agregados de los espacios a sistemas de terceros por `/api/public/v1` con clave por cliente, y avisa de hechos del dominio por webhooks CloudEvents 1.0 firmados con HMAC-SHA256 (D-23, D-44). Qué no hace: no entrega filas crudas, personas ni identificadores de dispositivos, no escribe en otros módulos y no sigue redirecciones.

## 2. API
- REST pública (`X-Api-Key`, contrato `public-api` 1.1.1): `GET /api/public/v1/spaces`, `/spaces/{space_id}`, `/current` (ETag y 304), `/series`, `/occupancy/series`, `/availability`, `/events`. Cada respuesta autenticada lleva `RateLimit-Limit`, `RateLimit-Remaining`, `RateLimit-Reset` y `Cache-Control: no-store`.
- REST de administración (`admin`; alta y revocación de clientes y cambios de webhooks con segundo factor reciente): `GET|POST /api/v1/api-clients`, `POST /api/v1/api-clients/{id}/revoke`, `GET /api/v1/api-clients/{id}/usage`; `GET|POST /api/v1/spaces/{space_id}/webhooks`, `PATCH|DELETE …/{webhook_id}`, `POST …/rotate-secret`, `POST …/test` (5 por hora), `GET …/deliveries`, `POST …/deliveries/{id}/redeliver` (20 por hora; 409 si la original sigue en vuelo o el webhook no está activo). El borrado bloquea la fila del webhook (comprobación y borrado en una transacción). Un webhook en pausa o deshabilitado se borra con su cola, y pausarlo sin cambiar la dirección no consulta DNS.
- Publica el evento `shared.WebhookDisabled` (webhook deshabilitado tras 10 entregas muertas seguidas); `notification` lo escucha sin depender de este módulo y avisa en la plataforma a los administradores activos.
- No publica API para otros módulos. Dependencias permitidas: `shared` (y `shared :: web`), `space`, `audit`, `telemetry`, `occupancy`, `booking` (y `booking :: query`), `alerting`, `reporting`, `scheduling`, `devices`, `identity`.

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
`api_client`, `api_client_space`, `api_client_usage_hour` (uso por hora de Lima), `webhook`, `webhook_delivery` (`redelivery_of` es la marca de reenvío, sin clave foránea para sobrevivir a la purga de la original), `webhook_delivery_attempt`; usa `rate_bucket` (ámbitos `api_client` y `webhook_admin`).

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
`IntegrationPrimitivesTest` (formato y hash de la clave, firma verificable y tabla anti-SSRF), `PublicApiFlowTest` (clave una sola vez, matriz de autenticación de CP-23, cuota y revocación, agregados sin datos personales), `WebhookFlowTest` (anti-SSRF al guardar, idempotencia, reintentos hasta `delivered`, redirección, DNS cambiado y reenvío con el mismo `event_id`), `PublicApiHardeningTest` (rutas codificadas y `HEAD`, serie horaria, una sola conexión, purga), `WebhookHardeningTest` (pausa y borrado, apartado de una en una, falla interna, doble reenvío, destinos IPv6), `PinnedHttpsTransportTest` (plazo total, IPv6 literal y certificado), `WebhookPollerIsolationTest` (receptor lento sin detener otras tareas, apagado ordenado), `ModuleBoundariesTest` (CP-03). Cliente de ejemplo y prueba de su verificador: `docs/examples/public-api-client/`.

## 7. Configuración
Claves en `application.yml` (`IntegrationSettings`): `spazia.integration.webhook.request-wait` (espera máxima de respuesta del receptor, 10 s), `backoff`, `jitter`, `max-attempts`, `disable-after-dead`, `poll-interval`, `signature-tolerance`, `secret-kek-parameter`, `dispatcher.enabled`, y `spazia.integration.public-api.default-quota-per-minute`, `usage-retention-days` (90) y `usage-purge-cron` (03:50 de Lima). En `prod`, sin `secret-kek-parameter` se lee `/tesis-spazia/prod/integration/webhook-kek`, que crea `infra/tofu/persistent/webhook_kek.tf` (aplicar `persistent` antes de crear el primer webhook); fuera de `prod` la clave es efímera. El contrato `public-api` se empaqueta en `contract/` y es la única fuente de los alcances.

## Preguntas de defensa
1. **¿Por qué la clave de la API se guarda como huella?** Es aleatoria, de 32 B, de modo que basta SHA-256; una fuga de la base no entrega claves utilizables. Ver [`ApiKeys`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/integration/internal/ApiKeys.java).
2. **¿Cómo verifica el receptor un *webhook*?** Con la firma HMAC-SHA256 del secreto compartido, una tolerancia de tiempo y el `id` determinista del sobre para descartar repetidos. Ver [`WebhookDispatcher`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/integration/internal/WebhookDispatcher.java) y el [cliente de ejemplo](../../examples/public-api-client/).
3. **¿Cómo se evita que un *webhook* alcance la red interna (SSRF)?** Se bloquean los rangos privados y de metadatos al guardar y al enviar, se envía a la IP ya validada y no se siguen redirecciones. Ver [`DestinationGuard`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/integration/internal/DestinationGuard.java) y [`PinnedHttpsTransport`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/integration/internal/PinnedHttpsTransport.java).
4. **¿Por qué `integration` no consulta las tablas ajenas?** Usa las consultas publicadas de cada módulo, que exponen solo lo publicable. Ver [`PublicReadModel`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/integration/internal/PublicReadModel.java) y [`PublicApiFlowTest`](../../../backend/src/test/java/pe/edu/pucp/tesis/spazia/integration/internal/PublicApiFlowTest.java).
5. **¿Qué garantía de entrega tienen los *webhooks*?** Hay reintentos desde que la entrega está en la cola de salida; antes de eso, una caída puede perderla porque las publicaciones incompletas no se reenvían (límite abierto). Ver [`WebhookOutboxListener`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/integration/internal/WebhookOutboxListener.java).
