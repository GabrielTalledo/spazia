---
status: "proposed"
date: 2026-11-29
decision-makers: arquitecto de Spazia
consulted: seguridad, dev-core, dev-infra, qa
informed: tesista
---

# ADR-0026 · Fachada OGC SensorThings 1.1 de solo lectura sobre la API pública, apagada por omisión

## 1. Contexto

FE-89 pedía un adaptador al estándar OGC SensorThings. El Anexo A.6.3 de 02 la retiró («La API OpenAPI cubre la integración») y SD-14 mantuvo el retiro; DLT-004 la repuso en N4 para F5 como adaptador de solo lectura apagado por omisión, con activación auditada. DLT-046 (propuesto) fija su prueba CP-41: apagado → 404 en todas las rutas; encendido → auditado, 200 solo en el ámbito de la clave, `POST` → 405, valores iguales a los de la API pública en el mismo intervalo.

D-23 define la API pública (`/api/public/v1`) como de solo lectura y agregada, con clave por cliente, ámbito de espacios, cuota y límites (`public-api.openapi.yaml` 1.1.1). La fachada no debe abrir otra puerta a los datos ni duplicar reglas de privacidad.

## 2. Opciones consideradas

| Opción | Descripción | A favor | En contra |
|---|---|---|---|
| A · Sin cambio | Solo la API OpenAPI propia | Cero superficie nueva; es el motivo de A.6.3 | FE-89 queda sin cumplir; los integradores de ciudades inteligentes esperan SensorThings |
| B · Servidor SensorThings completo (FROST-Server u otro) con su base | Implementación certificable, con escritura y MQTT | Cobertura total del estándar | Otro servicio y otra base que operar y pagar (RNF-11); duplica los datos y sus reglas; la escritura contradice la naturaleza de la API pública |
| C · Fachada de solo lectura en `integration` | Traduce las entidades del estándar a los mismos servicios de la API pública, con la misma clave, ámbito y cuota, detrás del interruptor `sensorthings_facade` apagado por omisión | Sin datos ni reglas nuevas; mismo control de acceso; costo marginal; los valores coinciden por construcción | Cubre un subconjunto del estándar (sin escritura, sin MQTT, `$filter` limitado); no es certificable |

## 3. Decisión

Se elige **C**. El contrato `contracts/openapi/sensorthings.openapi.yaml` 1.0.0 declara 14 operaciones `GET` bajo `/sensorthings/v1.1` (Things, Locations, Datastreams, Observations, ObservedProperties, Sensors y sus navegaciones de un nivel) con `$top` ≤ 100, `$skip`, `$count`, `$orderby` y `$filter` solo por `phenomenonTime`, `$select` y `$expand` de un nivel; todo otro parámetro → 400. Correspondencia: `Thing` = espacio con datos públicos en el ámbito de la clave; `Datastream` = (espacio, variable); `Observation` = agregado horario (media, con mín., máx. y n en `parameters`), el mismo que `/series?step=hour`; `Sensor` es una clase de medición genérica, sin identificadores de nodo. El filtro del interruptor corre antes que la autenticación: apagado → 404 con cualquier método; encendido → métodos distintos de `GET` → 405 con `Allow: GET`. El interruptor `sensorthings_facade` se añade a `feature_switch` (semilla `false`) y su cambio se audita con `setFeatureSwitch`.

**Nota de la revisión (LOTE-F5-07).** El contrato sube a 1.1.0: `@iot.selfLink`, `navigationLink` y `nextLink` son absolutos, como los define el estándar, y salen de `spazia.integration.sensorthings.base-url`. No es un cambio aditivo frente a 1.0.0 (enlaces relativos); no afecta a consumidores porque la fachada no se había publicado y arranca apagada.

## 4. Consecuencias

**Buenas.**
- FE-89 se cumple sin abrir datos nuevos: todo lo que sale ya es público por D-23.
- CP-41 es comprobable por construcción (mismo servicio de series).
- Apagada, la fachada es indistinguible de una ruta inexistente; no amplía la superficie en prod.

**Malas.**
- Interoperabilidad parcial: clientes que esperan MQTT o `$filter` completo no funcionarán.
- Un contrato más que mantener en el arnés de contratos.

**Obligaciones.**
- Ruta `/sensorthings/*` en el enrutador de borde de la IaC en el mismo lote (`dev-infra`).
- Valores del CHECK de `feature_switch` y del enum de `setFeatureSwitch` (aditivos) en LOTE-F5-01.
- La prueba de igualdad con `/series` corre en CI con datos sembrados.

## 5. Mejor argumento en contra

A.6.3 ya juzgó que la API OpenAPI basta, y una fachada parcial podría dar la falsa impresión de conformidad con el estándar. Se responde que DLT-004 la repuso por pedido del tesista, que el contrato y la interfaz dicen «subconjunto de solo lectura» sin afirmar certificación, y que, al estar apagada por omisión, su costo operativo es nulo salvo cuando se mide.

## 6. Condición de cambio

Se reabre si un socio institucional exige conformidad certificada o MQTT de SensorThings (opción B con su ADR y análisis de costo), o si en F6 no hay ningún uso medido, caso en que se mantiene apagada y se documenta.

## 7. Verificación

- CP-41 completo (SPEC-030 R13 a R16): 404 apagado, 1 fila de auditoría al encender, 200 en el ámbito, 405 a `POST`, igualdad de media, mín., máx. y n con `/series?step=hour` en 24 h.
- Validación del contrato con `python -X utf8 scripts/ci/validate_contracts.py` y el arnés.
- Evidencia EV de CP-41 en LOTE-F5-08; la fachada se apaga al terminar la medición.
