// Registro de la ruta «/admin/models» (F4) en la lista única: aquí se marca `built` y se declaran sus vistas diferidas (SPEC-004 §2.9).
import { ACCESS } from "../../app/access";
import type { FeatureViews } from "../../app/featureViews";
import type { AppRoute } from "../../app/routes";

export const modelsRoute: AppRoute = {
  path: "/admin/models",
  label: "route.models",
  group: "admin",
  icon: "models",
  access: ACCESS.solo,
  phase: "F4",
  built: true,
};

export const modelsAfter = "/admin/nodes";

export const modelsViews: FeatureViews = {
  "/admin/models": () => import("./ModelsView"),
};
