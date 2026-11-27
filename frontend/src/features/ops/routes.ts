// Vistas de salud de la plataforma y registros por ruta de la lista única (app/routes.ts), cargadas bajo demanda (presupuesto del paquete).
import type { FeatureViews } from "../../app/featureViews";

export const opsViews: FeatureViews = {
  "/ops/logs": () => import("./LogsView"),
};
