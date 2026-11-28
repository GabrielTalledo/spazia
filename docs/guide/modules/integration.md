# Módulo `integration`

**Estado.** API pública de solo lectura y webhooks firmados de F4 (LOTE-F4-05, SPEC-022).

## 1. Responsabilidad
Abre los datos agregados de los espacios a sistemas de terceros por `/api/public/v1` con clave por cliente, y avisa de hechos del dominio por webhooks CloudEvents 1.0 firmados con HMAC-SHA256 (D-23, D-44). Qué no hace: no entrega filas crudas, personas ni identificadores de dispositivos, no escribe en otros módulos y no sigue redirecciones.

## 2. API
- REST pública (`X-Api-Key`, contrato `public-api` 1.1.1): `GET /api/public/v1/spaces`, `/spaces/{space_id}`, `/current` (ETag y 304), `/series`, `/occupancy/series`, `/availability`, `/events`. Cada respuesta autenticada lleva `RateLimit-Limit`, `RateLimit-Remaining`, `RateLimit-Reset` y `Cache-Control: no-store`.
- REST de administración (`admin`; alta y revocación de clientes y cambios de webhooks con segundo factor reciente): `GET|POST /api/v1/api-clients`, `POST /api/v1/api-clients/{id}/revoke`, `GET /api/v1/api-clients/{id}/usage`; `GET|POST /api/v1/spaces/{space_id}/webhooks`, `PATCH|DELETE …/{webhook_id}`, `POST …/rotate-secret`, `POST …/test` (5 por hora), `GET …/deliveries`, `POST …/deliveries/{id}/redeliver` (20 por hora).
- Publica el evento `WebhookDisabled` (webhook deshabilitado tras 10 entregas muertas seguidas); `notification` lo escucha y avisa en la plataforma a los administradores activos.
- Dependencias permitidas: `shared` (y `shared :: web`), `space`, `audit`, `telemetry`, `occupancy`, `booking` (y `booking :: query`), `alerting`, `reporting`, `scheduling`, `devices`, `identity`.

## 3. Piezas
| Pieza | Qué hace |
|---|---|
| `ApiKeyAuthenticationFilter` | Clave en la consulta (400), clave ausente o inválida (401 idéntico), cuota por minuto compartida en `rate_bucket` (429 con `Retry-After`), alcance por `x-scopes` del contrato (403), espacio fuera del alcance (404 idéntico al inexistente), parámetros no declarados (400). |
| `ApiKeys` | Clave `spz_<8>.<43>` de 32 B aleatorios; se guarda solo el prefijo y el SHA-256; comparación en tiempo constante. |
| `PublicApiController`, `PublicSeries` | Siete lecturas; series por hora o día local con huecos en nulo y `n = 0`; máximo 2000 puntos. |
| `PublicReadModel` | Adaptador sobre las consultas publicadas `PublicSpaceQuery` (space), `PublicReadingSeries` (telemetry), `PublicOccupancySeries` (occupancy) y `PublicNodeQuery` (devices); no lee tablas ajenas. |
| `WebhookController`, `WebhookStore` | Alta, edición, borrado, rotación, prueba, historial y reenvío; secreto AES-256-GCM (`SecretCipher`, KEK en SSM). |
| `WebhookOutbox`, `WebhookOutboxListener` | Sobre CloudEvents con `id` determinista por hecho de dominio; `ON CONFLICT` evita duplicados. |
| `WebhookDispatcher`, `WebhookPoller` | Toma lotes con `FOR UPDATE SKIP LOCKED`, firma, envía a la IP validada (`PinnedHttpsTransport`), espera 60 s, 300 s y 1800 s (± 10 %) y marca `dead` al cuarto fallo. |
| `DestinationGuard` | Solo `https` en el puerto 443, sin credenciales en la URL; bloquea rangos privados, de enlace local, metadatos, CGNAT, documentación y multidifusión (IPv4 e IPv6), al guardar y al enviar. |

## 4. Tablas
`api_client`, `api_client_space`, `api_client_usage_hour` (uso por hora de Lima), `webhook`, `webhook_delivery`, `webhook_delivery_attempt`; usa `rate_bucket` (ámbitos `api_client` y `webhook_admin`).

## 5. Eventos e invariantes
Consume `AlertChanged` (`opened` → `alert.opened`, `closed` → `alert.closed`), `ReportReady` (sin ruta de descarga), `TaskRunFinished` (solo con espacio) y `NodeStatusChanged` (con la etiqueta visible del nodo, nunca su UUID). Publica `WebhookDisabled` y pide auditoría de cada cambio administrativo sin la clave ni el secreto. Una clave solo lee lo que su alcance permite y ninguna ruta pública expone datos personales.

## 6. Pruebas
`IntegrationPrimitivesTest` (formato y hash de la clave, firma verificable y tabla anti-SSRF), `PublicApiFlowTest` (clave una sola vez, matriz de autenticación de CP-23, cuota y revocación, agregados sin datos personales), `WebhookFlowTest` (anti-SSRF al guardar, idempotencia, reintentos hasta `delivered`, redirección, DNS cambiado y reenvío con el mismo `event_id`), `ModuleBoundariesTest` (CP-03). Cliente de ejemplo: `docs/examples/public-api-client/`.

## 7. Configuración
Claves en `application.yml` (`IntegrationSettings`): `spazia.integration.webhook.request-wait` (espera máxima de respuesta del receptor, 10 s), `backoff`, `jitter`, `max-attempts`, `disable-after-dead`, `poll-interval`, `signature-tolerance`, `secret-kek-parameter`, `dispatcher.enabled`, y `spazia.integration.public-api.default-quota-per-minute`. El contrato `public-api` se empaqueta en `contract/` y es la única fuente de los alcances.
