// Vistas de la administración por ruta de la lista única (app/routes.ts), cargadas solo al entrar (LOTE-F2-03).
import type { FeatureViews } from "../../app/featureViews";

export const adminViews: FeatureViews = {
  "/admin/users": () => import("./UsersView"),
};
