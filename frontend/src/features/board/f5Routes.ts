// Activa el tablero del equipo (FE-15) y las incidencias (FE-20) con una sola entrada diferida: así la lista de dependencias
// de ambas vistas no engorda el paquete inicial (presupuesto).
import type { F5Registration } from "../../app/f5Routes";

const view = () => import("./TeamRoute");

export const f5Routes: readonly F5Registration[] = [
  { path: "/ops/board", built: true, view },
  { path: "/ops/incidents", built: true, view },
];
