---
status: "proposed"            # proposed | accepted | rejected | deprecated | superseded by ADR-####
date: AAAA-MM-DD
decision-makers: <quién decide>
consulted: <quién aporta criterio>
informed: <quién debe enterarse>
---

# ADR-#### · <tema en una frase>

Qué decisión se registra y qué IDs de diseño toca: D-##, SD-##, INV-##, RF-##, RNF-##, DLT-###. Si la decisión cambia el QUÉ del producto, además va un delta en el registro de deltas del diseño. Las cifras llevan su etiqueta: MEDIDO, CALCULADO o ESTIMADO; lo no verificado, [NO VERIFICADO]. Texto en español, sin nombres de herramientas de desarrollo ni del lugar de validación.

## 1. Contexto

Qué fuerza la decisión ahora: requisito o invariante que la exige, restricción (costo, tiempo, plataforma), evidencia disponible (EV-###) y qué pasa si no se decide.

## 2. Opciones

| Opción | Descripción | Ventajas | Desventajas |
|---|---|---|---|
| A | | | |
| B | | | |
| C | | | |

Incluye siempre la opción de no cambiar nada y las que el diseño ya descartó, con la razón.

## 3. Decisión

La opción elegida, en una o dos frases, y el criterio que la hizo ganar (escalabilidad, costo, coherencia con la arquitectura y los criterios que apliquen). Qué módulos, contratos, datos o recursos de nube cambian.

## 4. Consecuencias

- **Buenas.** Lo que se gana.
- **Malas.** Lo que se paga o se complica.
- **Obligaciones.** Qué se actualiza en el mismo *commit*: contratos, `docs/architecture/`, página del módulo en `docs/guide/`, especificación afectada.

## 5. Mejor argumento en contra

La objeción más fuerte a esta decisión, formulada como la formularía quien la defiende, y la respuesta. Si la respuesta es débil, dilo y pasa a la sección 6.

## 6. Condición de cambio

Qué hecho medible o cambio de contexto obliga a reabrir la decisión (umbral, medición, plazo, precio, requisito nuevo) y quién la reabre.

## 7. Verificación

Cómo se comprueba que la decisión se cumple: comando, prueba (PV-##, CP-##, prueba de módulo o de contrato), resultado esperado y fila de evidencia prevista (EV-###).
