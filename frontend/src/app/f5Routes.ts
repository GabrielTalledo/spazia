// Registros de F5 (LOTE-F5-01): cada lote activa sus rutas con `features/<f>/f5Routes.ts` (lista `f5Routes` de registros),
// sin tocar archivos de `app/`; así los lotes 02 a 07 no comparten archivos (F5-PLAN §3). Vite resuelve el descubrimiento;
// las pruebas e2e hacen lo mismo en Node (`e2e/rutas.ts`).
import { F5_DECLARED, applyRegistrations, type F5Entry, type F5Registration } from "./f5Declared";
import type { FeatureViews } from "./featureViews";

export { F5_DECLARED, applyRegistrations };
export type { F5Registration };

const modules = import.meta.glob<readonly F5Registration[]>("../features/*/f5Routes.ts", {
  eager: true,
  import: "f5Routes",
});

/** Registros que aportan los lotes de F5 desde sus carpetas. */
export const F5_REGISTRATIONS: readonly F5Registration[] = Object.values(modules).flat();

const composed = applyRegistrations(F5_DECLARED, F5_REGISTRATIONS);

export const F5_ROUTES: readonly F5Entry[] = composed.routes;

/** Vistas diferidas de F5 por ruta; el enrutador las suma a las de F2 a F4. */
export const F5_VIEWS: FeatureViews = composed.views;
