// Vistas de reportes por ruta de la lista única (app/routes.ts), cargadas bajo demanda (presupuesto del paquete).
import type { FeatureViews } from "../../app/featureViews";

export const reportsViews: FeatureViews = {
  "/ops/reports": () => import("./ReportsView"),
};
