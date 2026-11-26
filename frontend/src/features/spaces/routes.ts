// Vistas de los espacios por ruta de la lista única (app/routes.ts); cada una se descarga solo al entrar (DLT-040).
import type { FeatureViews } from "../../app/featureViews";

export const spacesViews: FeatureViews = {
  "/admin/spaces": () => import("./SpacesAdminView"),
};
