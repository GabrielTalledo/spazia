// Vistas de las reservas por ruta de la lista única (app/routes.ts); la vista se carga bajo demanda (presupuesto del paquete).
import type { FeatureViews } from "../../app/featureViews";

export const bookingsViews: FeatureViews = {
  "/bookings": () => import("./BookingsView"),
};
