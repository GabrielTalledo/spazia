// Activa la vista «Análisis» declarada y oculta en `app/f5Declared.ts` (FE-77, RF-33); se carga bajo demanda.
import type { F5Registration } from "../../app/f5Routes";

export const f5Routes: readonly F5Registration[] = [
  { path: "/ops/analysis", built: true, view: () => import("./AnalysisView") },
];
