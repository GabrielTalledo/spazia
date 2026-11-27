// Vista de la flota por ruta de la lista única (app/routes.ts), cargada solo al entrar (presupuesto del paquete).
import type { FeatureViews } from "../../app/featureViews";

export const devicesViews: FeatureViews = {
  "/admin/nodes": () => import("./FleetView"),
};
