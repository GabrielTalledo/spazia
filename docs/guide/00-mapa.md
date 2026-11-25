# Mapa del sistema

Esta página indica, para cada módulo del núcleo, dónde están su código, sus pruebas, sus contratos, sus datos, sus vistas, sus especificaciones y decisiones, su página de la guía y las funcionalidades que implementa. La tabla entre los marcadores se actualiza automáticamente; el texto fuera de ellos se escribe a mano y se conserva. Una raya («—») indica que esa ruta todavía no existe.

<!-- mapa:inicio -->
| Módulo | Código | Pruebas | Contratos | Migraciones y tablas | Vistas | SPEC | ADR | Guía | Funcionalidades |
|---|---|---|---|---|---|---|---|---|---|
| `space` | `backend/src/main/java/pe/edu/pucp/tesis/spazia/space/` | — | `contracts/examples/heartbeat/invalid/carries-space-id-inv06.json`<br>`contracts/examples/occupancy/invalid/carries-space-id-inv06.json`<br>`contracts/examples/readings/invalid/carries-space-id-inv06.json`<br>`contracts/openapi/spazia-api.openapi.yaml` | — | — | `docs/specs/SPEC-001-modelo-datos.md`<br>`docs/specs/SPEC-004-sistema-diseno.md`<br>`docs/specs/SPEC-006-cadena-datos.md` | — | `docs/guide/modules/space.md` | FE-41, FE-50, FE-80–FE-82, FE-98, FE-104–FE-106 |
| `devices` | `backend/src/main/java/pe/edu/pucp/tesis/spazia/devices/` | — | — | — | — | `docs/specs/SPEC-001-modelo-datos.md`<br>`docs/specs/SPEC-002-contratos.md`<br>`docs/specs/SPEC-003-modulos-seguridad-iac.md`<br>`docs/specs/SPEC-006-cadena-datos.md` | — | `docs/guide/modules/devices.md` | FE-51–FE-61, FE-63, FE-101, FE-103, FE-117 |
| `telemetry` | `backend/src/main/java/pe/edu/pucp/tesis/spazia/telemetry/` | — | `contracts/examples/readings/invalid/carries-node-id.json`<br>`contracts/examples/readings/invalid/carries-space-id-inv06.json`<br>`contracts/examples/readings/invalid/minute-not-aligned.json`<br>`contracts/examples/readings/invalid/missing-correlation-id-rnf20.json`<br>… y 10 más | — | — | `docs/specs/SPEC-006-cadena-datos.md` | — | `docs/guide/modules/telemetry.md` | FE-36, FE-39, FE-40, FE-42, FE-45, FE-99 |
| `occupancy` | `backend/src/main/java/pe/edu/pucp/tesis/spazia/occupancy/` | — | `contracts/asyncapi/node-messaging.asyncapi.yaml`<br>`contracts/examples/occupancy/invalid/carries-space-id-inv06.json`<br>`contracts/examples/occupancy/invalid/ok-with-null-count.json`<br>`contracts/examples/occupancy/invalid/reason-on-demand.json`<br>… y 9 más | — | — | `docs/specs/SPEC-002-contratos.md`<br>`docs/specs/SPEC-003-modulos-seguridad-iac.md` | — | `docs/guide/modules/occupancy.md` | FE-64–FE-67, FE-69–FE-71 |
| `alerting` | `backend/src/main/java/pe/edu/pucp/tesis/spazia/alerting/` | — | — | — | — | — | — | `docs/guide/modules/alerting.md` | FE-43, FE-44, FE-72, FE-100, FE-108, FE-109 |
| `recommendation` | `backend/src/main/java/pe/edu/pucp/tesis/spazia/recommendation/` | — | `contracts/openapi/spazia-api.openapi.yaml` | — | — | — | — | `docs/guide/modules/recommendation.md` | — |
| `booking` | `backend/src/main/java/pe/edu/pucp/tesis/spazia/booking/` | `backend/src/test/java/pe/edu/pucp/tesis/violationfixture/booking/` | — | — | — | — | — | `docs/guide/modules/booking.md` | FE-01–FE-11, FE-13, FE-22 |
| `notification` | `backend/src/main/java/pe/edu/pucp/tesis/spazia/notification/` | — | `contracts/openapi/spazia-api.openapi.yaml` | — | — | `docs/specs/SPEC-001-modelo-datos.md`<br>`docs/specs/SPEC-002-contratos.md`<br>`docs/specs/SPEC-003-modulos-seguridad-iac.md` | — | `docs/guide/modules/notification.md` | FE-28–FE-35, FE-37, FE-38, FE-87, FE-88, FE-90 |
| `reporting` | `backend/src/main/java/pe/edu/pucp/tesis/spazia/reporting/` | — | — | — | — | `docs/specs/SPEC-003-modulos-seguridad-iac.md` | — | `docs/guide/modules/reporting.md` | FE-12, FE-46–FE-49, FE-73, FE-76–FE-78, FE-86, FE-111, FE-115 |
| `scheduling` | `backend/src/main/java/pe/edu/pucp/tesis/spazia/scheduling/` | — | — | — | — | — | — | `docs/guide/modules/scheduling.md` | FE-15, FE-18–FE-21, FE-24, FE-118 |
| `assistant` | `backend/src/main/java/pe/edu/pucp/tesis/spazia/assistant/` | — | `contracts/openapi/spazia-api.openapi.yaml` | — | — | — | — | `docs/guide/modules/assistant.md` | FE-74, FE-75, FE-110, FE-113, FE-114, FE-116 |
| `operations` | `backend/src/main/java/pe/edu/pucp/tesis/spazia/operations/` | — | — | — | — | `docs/specs/SPEC-004-sistema-diseno.md` | — | `docs/guide/modules/operations.md` | FE-26, FE-62 |
| `integration` | `backend/src/main/java/pe/edu/pucp/tesis/spazia/integration/` | — | — | — | — | `docs/specs/SPEC-004-sistema-diseno.md` | — | `docs/guide/modules/integration.md` | FE-89 |
| `identity` | `backend/src/main/java/pe/edu/pucp/tesis/spazia/identity/` | `backend/src/test/java/pe/edu/pucp/tesis/violationfixture/identity/internal/` | — | — | — | `docs/specs/SPEC-001-modelo-datos.md`<br>`docs/specs/SPEC-002-contratos.md`<br>`docs/specs/SPEC-003-modulos-seguridad-iac.md`<br>`docs/specs/SPEC-004-sistema-diseno.md` | — | `docs/guide/modules/identity.md` | FE-83–FE-85, FE-91–FE-95, FE-97, FE-107, FE-112 |
| `audit` | `backend/src/main/java/pe/edu/pucp/tesis/spazia/audit/` | — | — | — | — | — | — | `docs/guide/modules/audit.md` | — |
| `shared` | `backend/src/main/java/pe/edu/pucp/tesis/spazia/shared/` | `backend/src/test/java/pe/edu/pucp/tesis/spazia/shared/` | — | — | — | `docs/specs/SPEC-004-sistema-diseno.md`<br>`docs/specs/SPEC-005-esqueletos.md` | `docs/adr/ADR-0003-cadena-de-herramientas-web.md` | `docs/guide/modules/shared.md` | FE-96 |
<!-- mapa:fin -->

## Fuera del núcleo

| Pieza | Código | Pruebas | Guía | Procedimiento |
|---|---|---|---|---|
| Web | `frontend/` (CSP: `frontend/csp/`, `frontend/vite.config.ts`) | `frontend/src/**/*.test.*`, `frontend/e2e/` | [`web.md`](web.md) | — |
| Nodo de borde | `edge/` | `edge/tests/` | [`edge.md`](edge.md) | — |
| Infraestructura como código | `infra/tofu/{bootstrap,persistent,environment}/`, `.github/workflows/infra.yml` | `infra/tofu/*/tests/*.tftest.hcl` | [`infra.md`](infra.md) | [`../runbooks/remote-state.md`](../runbooks/remote-state.md) |
