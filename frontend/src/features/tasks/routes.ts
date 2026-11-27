// Vistas de tareas programadas por ruta de la lista única (app/routes.ts), cargadas bajo demanda (presupuesto del paquete).
import type { FeatureViews } from "../../app/featureViews";

export const tasksViews: FeatureViews = {
  "/ops/tasks": () => import("./TasksView"),
};
