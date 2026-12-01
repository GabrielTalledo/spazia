// Vista del desempeño de alarmas por ruta de la lista única (app/routes.ts), cargada bajo demanda (presupuesto del paquete).
import type { FeatureViews } from "../../app/featureViews";

export const alarmPerformanceViews: FeatureViews = {
  "/ops/alarm-performance": () => import("./AlarmPerformanceView"),
};
