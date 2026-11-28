// Registro de la ruta «/» (F4) en la lista única: aquí se marca `built` y se declaran sus vistas diferidas (SPEC-004 §2.9).
import { ACCESS } from "../../app/access";
import type { FeatureViews } from "../../app/featureViews";
import type { AppRoute } from "../../app/routes";

export const homeRoute: AppRoute = {
  path: "/",
  label: "route.home",
  group: "main",
  icon: "home",
  access: ACCESS.todos,
  phase: "F4",
  built: true,
};

export const homeAfter = "";

export const homeViews: FeatureViews = { "/": () => import("./HomeView") };
