// Vistas de las alertas por ruta de la lista única (app/routes.ts); la vista se carga bajo demanda (presupuesto del paquete).
import type { FeatureViews } from "../../app/featureViews";

export const alertsViews: FeatureViews = {
  "/ops/alerts": () => import("./AlertsView"),
};
