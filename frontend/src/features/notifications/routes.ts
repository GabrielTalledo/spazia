// Vistas de notificaciones por ruta de la lista única (app/routes.ts), cargadas bajo demanda (presupuesto del paquete).
// «Avisos» aloja el centro de notificaciones (FE-36, SPEC-004 §2.9).
import type { FeatureViews } from "../../app/featureViews";

export const notificationsViews: FeatureViews = {
  "/notices": () => import("./NotificationsView"),
};
