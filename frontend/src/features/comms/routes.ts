// Registro de la ruta «/ops/comms» (F4) en la lista única: aquí se marca `built` y se declaran sus vistas diferidas (SPEC-004 §2.9).
import { ACCESS } from "../../app/access";
import type { FeatureViews } from "../../app/featureViews";
import type { AppRoute } from "../../app/routes";

export const commsRoute: AppRoute = {
  path: "/ops/comms",
  label: "route.comms",
  group: "operations",
  icon: "comms",
  access: ACCESS.operacion,
  phase: "F4",
  built: true,
};

export const commsAfter = "/ops/stats";

export const commsViews: FeatureViews = { "/ops/comms": () => import("./CommsView") };
