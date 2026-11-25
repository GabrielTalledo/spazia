# Guía de comprensión del sistema

Texto en español académico, sin relleno y con diagramas, escrito progresivamente para que quien mantiene o defiende el sistema pueda entender cada pieza y explicar por qué es así (06 §4.4). Se amplía al cerrar cada especificación: la página del módulo afectado se actualiza en el mismo *commit* (06 §4.3).

## Índice

| Página | Contenido previsto | Estado |
|---|---|---|
| `00-mapa.md` | El sistema en una página: módulos, código, contratos, tablas, vistas, pruebas, especificaciones y ADR. Lo genera un guion; no se escribe a mano | generado (tabla) y completado (fuera del núcleo) |
| [`modules/`](modules/README.md) | Una página por módulo del núcleo (16): responsabilidad, API, tablas, eventos, invariantes que protege, pruebas y decisiones | pendiente |
| [`flows/`](flows/README.md) | Flujos por rol y por funcionalidad, con diagramas de secuencia | pendiente |
| `database.md` | Entidades, claves, particiones e índices, y por qué | borrador (SPEC-001) |
| `security.md` | Identidad con Google y TOTP, autorización por rol y espacio, perímetro con CDN y filtrado, límites de tasa, reversión y restauración, conjuntos de la IaC y por qué; se apoya en [`../architecture/modules.md`](../architecture/modules.md) y [`../architecture/sequences.md`](../architecture/sequences.md) | pendiente (SPEC-003) |
| [`infra.md`](infra.md) | Conjuntos de OpenTofu, estado remoto con bloqueo nativo, roles de la CI con OIDC, deriva diaria, presupuesto adoptado y cabeceras de la CDN | escrita (LOTE-F0-07) |
| [`protocols.md`](protocols.md) | MQTT 5 con TLS mutuo y X.509, *Shadow*, *Jobs*, REST, SSE, OIDC con PKCE, *webhooks* con HMAC y CloudEvents | esqueleto |
| `contracts.md` | Contratos v1: sobre de mensajes, nulos frente a ceros, órdenes y su vigencia, tópicos, API del núcleo y pública, SSE, herramientas del asistente, compatibilidad y cómo se comprueban | pendiente (SPEC-002) |
| [`concepts.md`](concepts.md) | IoT de borde y nube, almacenar y reenviar, idempotencia, histéresis y LTTB; detección de objetos (redes convolucionales, detectores de una etapa, precisión, exhaustividad y mAP, cuantización e inferencia en el borde); modelos de lenguaje (*tokens*, uso de herramientas, caché de *prompt*, alucinación y verificación de cifras, riesgos de seguridad de las aplicaciones con modelos de lenguaje); APIs (REST, OpenAPI, versionado, cuotas) | esqueleto |
| [`defense.md`](defense.md) | Preguntas por módulo enlazadas al kit de defensa del documento 05 | esqueleto |

## Reglas

- Cada página cita los identificadores de diseño que explica (D-##, SD-##, INV-##, RF-##, DLT-###) y los enlaza con la ADR o la especificación correspondiente.
- Una cifra solo aparece con su etiqueta MEDIDO, CALCULADO o ESTIMADO y su fila de evidencia (EV-###).
- Lo que el diseño no define se escribe «pendiente de F0» o «pendiente de la especificación», no se supone.
- Los diagramas usan Mermaid y la convención de colores de `docs/architecture/README.md`.

**Estado.** Índice creado; ninguna página escrita todavía.
