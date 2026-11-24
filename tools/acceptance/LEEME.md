# Escenarios de aceptación protegidos

Escenarios escritos por el rol de aseguramiento de calidad (`qa`) a partir de cada especificación y antes de
implementarla. Verifican la intención del requisito, no una solución concreta.

**Acceso.** Quienes implementan no leen ni editan esta carpeta. Ante una falla, `qa` describe lo observado
frente a lo esperado sin revelar el escenario.

**Formato.**
- Todo escenario es `tools/acceptance/*.spec.ts` con el identificador del requisito o flujo en su nombre
  (`SPEC`, `FE`, `RF`, `INV`, `PV` o `CP` seguido de `-<número>`; por ejemplo `FE-12_reserva-de-espacio.spec.ts`).
  `tools/verify` rechaza otra extensión u otro nombre.
- Flujos de interfaz: Playwright. API y mensajería: Playwright (`request`) o `node:test` contra la API y el
  *broker*; si se fija otro marco, se cambian a la vez este archivo y el control de `tools/verify`.
- Ejecución local sin Playwright: `node --experimental-strip-types --test tools/acceptance/<archivo>` (Node ≥ 22).
- La CI los ejecuta en `main` y en las compuertas de cierre.

**Control.** `tools/verify` comprueba que cada archivo lleve el identificador en su nombre.

**Estado.** Vacía a propósito: los escenarios se agregan junto con cada especificación.
