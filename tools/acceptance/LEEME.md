# Escenarios de aceptación protegidos

Escenarios escritos por el rol de aseguramiento de calidad (`qa`) a partir de cada especificación y antes de
implementarla. Verifican la intención del requisito, no una solución concreta.

**Acceso.** Quienes implementan no leen ni editan esta carpeta. Ante una falla, `qa` describe lo observado
frente a lo esperado sin revelar el escenario.

**Formato.**
- Flujos de interfaz: `tools/acceptance/*.spec.ts` (Playwright), un archivo por flujo con el identificador del
  flujo en su nombre (por ejemplo `FE-12_reserva-de-espacio.spec.ts`).
- API y mensajería: con el marco que se fije al preparar las pruebas de integración; mismo criterio de nombre.
- La CI los ejecuta en `main` y en las compuertas de cierre.

**Control.** `tools/verify` comprueba que cada archivo lleve el identificador en su nombre.

**Estado.** Vacía a propósito: los escenarios se agregan junto con cada especificación.
