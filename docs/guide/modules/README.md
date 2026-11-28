# Módulos del núcleo

Una página por módulo del núcleo (Spring Modulith, paquete `pe.edu.pucp.tesis.spazia`), con el nombre `<módulo>.md`. Los módulos y sus responsabilidades están en `docs/architecture/c4-components.md`.

## Estructura de cada página

1. **Responsabilidad.** Qué hace el módulo y qué no hace.
2. **API.** Interfaces públicas y eventos que publica o consume.
3. **Tablas.** Entidades que posee y claves, índices o particiones relevantes.
4. **Eventos.** Eventos internos y externos.
5. **Invariantes que protege.** INV-## con la prueba que las verifica.
6. **Pruebas.** Pruebas de módulo, de contrato y de aceptación.
7. **Decisiones.** D-##, SD-## y ADR que lo explican.

## Índice

| Módulo | Página |
|---|---|
| `space` | [`space.md`](space.md) |
| `devices` | [`devices.md`](devices.md) |
| `telemetry` | [`telemetry.md`](telemetry.md) |
| `occupancy` | [`occupancy.md`](occupancy.md) |
| `alerting` | [`alerting.md`](alerting.md) |
| `recommendation` | [`recommendation.md`](recommendation.md) |
| `booking` | [`booking.md`](booking.md) |
| `notification` | [`notification.md`](notification.md) |
| `reporting` | [`reporting.md`](reporting.md) |
| `scheduling` | [`scheduling.md`](scheduling.md) |
| `assistant` | [`assistant.md`](assistant.md) |
| `operations` | [`operations.md`](operations.md) |
| `integration` | [`integration.md`](integration.md) |
| `identity` | [`identity.md`](identity.md) |
| `audit` | [`audit.md`](audit.md) |
| `shared` | [`shared.md`](shared.md) |

El estado de cada módulo se declara al inicio de su página. Páginas hermanas: [`../web.md`](../web.md) (web) y [`../edge.md`](../edge.md) (nodo y emulador).
