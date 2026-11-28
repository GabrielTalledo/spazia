// Registro de la ruta «/assistant» (F4) en la lista única: aquí se marca `built` y se declaran sus vistas diferidas (SPEC-004 §2.9).
import { ACCESS } from "../../app/access";
import type { FeatureViews } from "../../app/featureViews";
import type { AppRoute } from "../../app/routes";

export const assistantRoute: AppRoute = {
  path: "/assistant",
  label: "route.assistant",
  group: "main",
  icon: "assistant",
  access: ACCESS.usuarioReducido,
  phase: "F4",
  built: true,
};

export const assistantAfter = "/bookings";

export const assistantViews: FeatureViews = { "/assistant": () => import("./AssistantView") };
