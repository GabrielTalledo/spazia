# Contratos · OpenAPI

Especificaciones OpenAPI 3.1 de la API REST (rutas en plural y `kebab-case` bajo `/api/v1`) y del chat del
asistente. Los errores siguen RFC 9457 con mensajes en español claro, sin detalles internos.

**Estado.** `spazia-api.openapi.yaml` (`/api/v1`, flujo SSE, asistente y herramientas T-01..T-21) y `public-api.openapi.yaml` (`/api/public/v1`, solo lectura con clave de cliente), ambos OpenAPI 3.1 (SPEC-002).

**F5 (SPEC-030).** `public-api.openapi.yaml` 1.2.0 suma, de forma aditiva, los datos abiertos sin clave bajo
`/api/public/v1/open-data/datasets` (agregados de una hora o más, supresión con k ≥ 5 como `null` y `suppressed=true`,
CC BY 4.0, caché pública de 1 h y 60 solicitudes por minuto por IP; ADR-0029). `sensorthings.openapi.yaml` 1.1.0 es la
fachada OGC SensorThings 1.1 de solo lectura bajo `/sensorthings/v1.1` (14 operaciones `GET`, otros métodos 405 con
`Allow: GET`, 404 con el interruptor apagado, enlaces `@iot.*Link` absolutos desde 1.1.0; ADR-0026). Sus rutas siguen la forma del estándar (`Things({id})`), por eso
el arnés la revisa con `check_sensorthings` en `contracts/harness/run.py` y no con la regla de `kebab-case`.
