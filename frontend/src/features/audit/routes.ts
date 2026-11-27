// Vistas de auditoría por ruta de la lista única (app/routes.ts), cargadas bajo demanda (presupuesto del paquete).
import type { FeatureViews } from "../../app/featureViews";

export const auditViews: FeatureViews = {
  "/admin/audit": () => import("./AuditView"),
};
