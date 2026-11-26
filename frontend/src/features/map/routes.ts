// Vistas del mapa del espacio por ruta de la lista única (app/routes.ts); cada una se descarga solo al entrar (DLT-040).
import type { FeatureViews } from "../../app/featureViews";

export const mapViews: FeatureViews = {
  "/map": () => import("./MapView"),
};
