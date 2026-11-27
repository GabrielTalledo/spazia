// Vistas de salud de la plataforma y registros por ruta de la lista única (app/routes.ts), cargadas bajo demanda (presupuesto del paquete).
// «Salud y respaldo» vive en /admin/backup y es solo del administrador (FE-92, FE-97).
import type { FeatureViews } from "../../app/featureViews";

export const opsViews: FeatureViews = {
  "/ops/logs": () => import("./LogsView"),
  "/admin/costs": () => import("./CostsView"),
  "/admin/backup": () => import("./HealthView"),
};
