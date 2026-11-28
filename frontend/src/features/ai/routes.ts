// Registro de la ruta «/admin/ai» (F4) en la lista única: aquí se marca `built` y se declaran sus vistas diferidas (SPEC-004 §2.9).
import { ACCESS } from "../../app/access";
import type { FeatureViews } from "../../app/featureViews";
import type { AppRoute } from "../../app/routes";

export const aiRoute: AppRoute = {
  path: "/admin/ai",
  label: "route.ai",
  group: "admin",
  icon: "ai",
  access: ACCESS.solo,
  phase: "F4",
  built: true,
};

export const aiAfter = "/admin/models";

export const aiViews: FeatureViews = {
  "/admin/ai": () => import("../ai-admin/AiAdminView"),
};
