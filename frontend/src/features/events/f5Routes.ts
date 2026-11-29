// LOTE-F5-02 activa «Eventos y calendario»; la vista se carga bajo demanda.
import type { F5Registration } from "../../app/f5Routes";

export const f5Routes: readonly F5Registration[] = [
  { path: "/events", built: true, view: () => import("./EventsView") },
];
