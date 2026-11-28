// Vistas de la identidad y la cuenta por ruta de la lista única (app/routes.ts), cargadas solo al entrar (LOTE-F2-03).
import type { FeatureViews } from "../../app/featureViews";

export const identityViews: FeatureViews = {
  "/profile": () => import("./ProfileView"),
  "/privacy": () => import("./privacy/PrivacyView"),
};
