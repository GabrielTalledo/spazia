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

| Módulo | Página | Estado |
|---|---|---|
| `space` | `space.md` | esqueleto (sin lógica ni tablas) |
| `devices` | `devices.md` | esqueleto (sin lógica ni tablas) |
| `telemetry` | `telemetry.md` | esqueleto (sin lógica ni tablas) |
| `occupancy` | `occupancy.md` | esqueleto (sin lógica ni tablas) |
| `alerting` | `alerting.md` | esqueleto (sin lógica ni tablas) |
| `recommendation` | `recommendation.md` | esqueleto (sin lógica ni tablas) |
| `booking` | `booking.md` | esqueleto (sin lógica ni tablas) |
| `notification` | `notification.md` | esqueleto (sin lógica ni tablas) |
| `reporting` | `reporting.md` | esqueleto (sin lógica ni tablas) |
| `scheduling` | `scheduling.md` | esqueleto (sin lógica ni tablas) |
| `assistant` | `assistant.md` | esqueleto (sin lógica ni tablas) |
| `operations` | `operations.md` | esqueleto (sin lógica ni tablas) |
| `integration` | `integration.md` | esqueleto (sin lógica ni tablas) |
| `identity` | `identity.md` | esqueleto (sin lógica ni tablas) |
| `audit` | `audit.md` | esqueleto (sin lógica ni tablas) |
| `shared` | `shared.md` | implementado en el esqueleto |

**Estado.** Páginas escritas para los 16 módulos. `shared` está implementado (cadena de filtros, `Problem`, `getHealth`); los otros 15 son esqueletos con su paquete y sus fronteras verificadas (CP-03), sin API pública, tablas ni eventos hasta F1. Las dependencias de `integration` ya figuran en su declaración; el contenido de `shared` quedó fijado en SPEC-005. Páginas hermanas: `../web.md` (esqueleto web) y `../edge.md` (nodo y emulador).
