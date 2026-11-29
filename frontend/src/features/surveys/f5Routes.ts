// Activa la ruta de encuestas para todas las personas: la vista cambia según su papel (FE-38).
import { ACCESS } from "../../app/access";
import type { F5Registration } from "../../app/f5Routes";

export const f5Routes: readonly F5Registration[] = [
  { path: "/ops/surveys", built: true, access: ACCESS.usuarioReducido, view: () => import("./SurveysView") },
];
