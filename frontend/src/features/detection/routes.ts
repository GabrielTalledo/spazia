// Registro de la ruta «/ops/detection» (F4) en la lista única: aquí se marca `built` y se declaran sus vistas diferidas (SPEC-004 §2.9).
import { ACCESS } from "../../app/access";
import type { FeatureViews } from "../../app/featureViews";
import type { AppRoute } from "../../app/routes";

export const detectionRoute: AppRoute = {
  path: "/ops/detection",
  label: "route.detection",
  group: "operations",
  icon: "detection",
  access: ACCESS.operacion,
  phase: "F4",
  built: true,
};

export const detectionAfter = "/ops/devices";

export const detectionViews: FeatureViews = {
  "/ops/detection": () => import("./DetectionView"),
};
