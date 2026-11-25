# Protocolos

Explica los protocolos del sistema y por qué se eligieron (06 §4.4): MQTT 5 con TLS mutuo y X.509, *Shadow* y *Jobs* de AWS IoT, REST, SSE, OIDC con PKCE, *webhooks* con HMAC y CloudEvents.

| Sección | Qué responde | Decisiones y requisitos | Se escribe en |
|---|---|---|---|
| MQTT 5, TLS mutuo y X.509 | Cómo el nodo publica sin credenciales compartidas | D-01, D-05, RS-12 | F1 (cadena de datos) |
| *Shadow* y *Jobs* | Cómo se entrega la configuración y se despliegan archivos | D-07, SPEC-002 | F1 |
| REST y SSE | Contrato de `/api/v1` y flujo de eventos al navegador | D-08, CP-02 | F1 y F2 |
| OIDC con PKCE | Ingreso de las personas | D-09 | F2 |
| *Webhooks* con HMAC y CloudEvents | Integración con terceros | D-16 | F4 |

**Estado.** Esqueleto de la estructura; ninguna sección escrita todavía. Cada una se completa al cerrar la especificación que la define y cita sus fuentes y sus pruebas.
