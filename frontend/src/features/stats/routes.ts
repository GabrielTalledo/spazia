// Vistas de estadísticas por ruta de la lista única (app/routes.ts), cargadas bajo demanda (presupuesto del paquete).
// `/ops/stats` reúne indicadores, patrones, calidad, reservas, metas y exportación (LOTE-F3-03).
import type { FeatureViews } from "../../app/featureViews";

export const statsViews: FeatureViews = {
  "/ops/stats": () => import("./StatsView"),
};
