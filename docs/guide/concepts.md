# Conceptos

Base conceptual para entender y defender el sistema (06 §4.4). Cada concepto se explica en pocas líneas, con un ejemplo del propio sistema y el módulo donde aparece.

| Tema | Conceptos | Módulos |
|---|---|---|
| IoT de borde y nube | Almacenar y reenviar, idempotencia, histéresis, LTTB | `telemetry`, `devices` |
| Detección de objetos | Redes convolucionales, detectores de una etapa, precisión, exhaustividad y mAP, cuantización e inferencia en el borde | `occupancy` |
| IA generativa | Modelos de lenguaje, *tokens*, uso de herramientas, caché de *prompt*, alucinación y verificación de cifras, riesgos de seguridad de las aplicaciones con modelos de lenguaje | `assistant` |
| APIs | REST, OpenAPI, versionado, cuotas | `integration` |
| Infraestructura como código | Estado declarativo, plan y aplicación, bloqueo del estado, deriva, identidad federada por OIDC sin claves estáticas, mínimo privilegio y límite de permisos | `infra` ([`infra.md`](infra.md)) |
| Seguridad web | Política de seguridad de contenido (CSP) con *hash*, cabeceras de seguridad, origen protegido detrás de una CDN | `web`, `shared` |

**Estado.** Esqueleto de la estructura; cada concepto se escribe cuando el módulo que lo usa llega a su especificación. Una cifra solo aparece con su etiqueta y su fila de evidencia.
