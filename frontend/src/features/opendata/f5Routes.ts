// Activa la ruta de datos abiertos del administrador (FE-90).
import type { F5Registration } from "../../app/f5Routes";

export const f5Routes: readonly F5Registration[] = [
  { path: "/admin/open-data", built: true, view: () => import("./OpenDataView") },
];
