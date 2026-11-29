// Activa el registro de activos (FE-26) y las plantillas de espacio (FE-81) con una sola entrada diferida, para que la
// lista de dependencias de ambas vistas no engorde el paquete inicial (presupuesto).
import type { F5Registration } from "../../app/f5Routes";

const view = () => import("./AssetsRoute");

export const f5Routes: readonly F5Registration[] = [
  { path: "/ops/assets", built: true, view },
  { path: "/admin/space-templates", built: true, view },
];
