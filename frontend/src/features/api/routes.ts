// Registro de la ruta «/admin/api» (F4) en la lista única: aquí se marca `built` y se declaran sus vistas diferidas (SPEC-004 §2.9).
import { ACCESS } from "../../app/access";
import type { FeatureViews } from "../../app/featureViews";
import type { AppRoute } from "../../app/routes";

export const apiRoute: AppRoute = {
  path: "/admin/api",
  label: "route.api",
  group: "admin",
  icon: "api",
  access: ACCESS.solo,
  phase: "F4",
  built: true,
};

export const apiAfter = "/admin/ai";

export const apiViews: FeatureViews = {
  "/admin/api": () => import("../api-admin/ApiAdminView"),
};
