---
status: "accepted"
date: 2026-11-25
decision-makers: arquitecto del proyecto; aprueba el tesista
consulted: responsable de la web (LOTE-F0-06)
informed: responsables del núcleo y de calidad
---

# ADR-0003 · Cadena de herramientas de la web con TypeScript 7

Registra cómo se verifica y se generan tipos en la web cuando se usa TypeScript 7.0.2, que no ofrece API de JavaScript. Toca FE-96 (catálogo único de textos y regla `no-ui-literals`), RNF-17 (presupuesto del *bundle*) y el contrato OpenAPI como fuente de los tipos de la API. No cambia el QUÉ del producto: no requiere delta. Las cifras son MEDIDAS en el *build* de LOTE-F0-06.

## 1. Contexto

- `typescript-eslint` y `openapi-typescript` dependen de la API de JavaScript de TypeScript, que TypeScript 7 no expone; no resuelven con esa versión (observado por el implementador de la web en F0-06; sin fila EV todavía).
- FE-96 exige impedir literales de interfaz con una regla de ESLint; la regla necesita un analizador sintáctico de TSX.
- Los tipos de la API deben salir del OpenAPI de `contracts/` y no escribirse a mano.
- Si no se decide, el esqueleto web queda sin verificación de literales ni tipos generados.

## 2. Opciones

| Opción | Descripción | Ventajas | Desventajas |
|---|---|---|---|
| A | Fijar TypeScript 5.9 en todo el proyecto | Herramientas estándar sin ajustes | Se renuncia al compilador nativo de TS 7 sin necesidad |
| B | TS 7 para compilar; analizador `oxc-parser` propio para ESLint y generación de tipos con `npx` (TS 5.9.3 y `openapi-typescript` 7.13.0) | Mantiene TS 7; regla con prueba propia; tipos desde el contrato | Dos piezas a mantener; `no-unused-vars` lo cubre `noUnusedLocals` |
| C | No verificar literales ni generar tipos | Menos piezas | Incumple FE-96 y reabre el contrato a deriva |
| D | Mantener el *status quo* (sin web) | — | No existe: F0-06 exige el esqueleto |

## 3. Decisión

Opción B: `tsc` de TypeScript 7 compila y revisa tipos; `eslint-rules/no-ui-literals.js` usa `eslint-rules/oxc-parser.js` y tiene su prueba; `scripts/gen-api.mjs` genera tipos con `npx` fijando TS 5.9.3 y `openapi-typescript` 7.13.0. Criterios: cumplir FE-96 y el contrato sin retroceder de versión mayor. Cambian `frontend/` y `docs/architecture/versions.md`.

Decisión: aceptada el 2026-11-25 al especificar LOTE-F1-01, cuyo paso de regenerar `frontend/src/api/schema.d.ts` (SPEC-006 T2) depende de `scripts/gen-api.mjs`, como exige AUD-F0-05. Motivo: es la única opción que cumple FE-96 y deriva los tipos del contrato (paso 1 del método) sin retroceder de versión mayor; las versiones fijadas se tomaron de sus registros oficiales en LOTE-F0-06 (paso 2).

## 4. Consecuencias

- **Buenas.** FE-96 se comprueba en el `lint`; tipos de API derivados del contrato.
- **Malas.** Dos analizadores conviven; `npx` depende de red en la generación.
- **Obligaciones.** `versions.md` (hecho) y la página del módulo web en `docs/guide/`.

## 5. Mejor argumento en contra

«Un analizador propio es código de mantenimiento que la comunidad ya resuelve.» Respuesta: la comunidad aún no resuelve TS 7; la regla es pequeña, tiene prueba y se reemplaza al salir `typescript-eslint` compatible (sección 6).

## 6. Condición de cambio

Reabrir cuando `typescript-eslint` y `openapi-typescript` publiquen soporte para TypeScript 7 o cuando el analizador propio falle en un caso real de TSX. La reabre el responsable de la web.

## 7. Verificación

`npm run lint` y `npm test` en `frontend/` (la regla tiene su `RuleTester`); escenario protegido de FE-96; `npm run build && npm run budget`. Evidencia prevista: EV de FE-96 y del presupuesto (117,55 kB JS+CSS gzip, MEDIDO).
