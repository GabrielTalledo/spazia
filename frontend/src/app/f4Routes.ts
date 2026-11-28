// Rutas de F4 registradas por cada funcionalidad en su carpeta; el orden de la lista da el orden del menú en cada punto de inserción.
import { aiAfter, aiRoute, aiViews } from "../features/ai/routes";
import { apiAfter, apiRoute, apiViews } from "../features/api/routes";
import { assistantAfter, assistantRoute, assistantViews } from "../features/assistant/routes";
import { commsAfter, commsRoute, commsViews } from "../features/comms/routes";
import { detectionAfter, detectionRoute, detectionViews } from "../features/detection/routes";
import { homeAfter, homeRoute, homeViews } from "../features/home/routes";
import { modelsAfter, modelsRoute, modelsViews } from "../features/models/routes";

export const F4_ROUTES = [
  { route: homeRoute, after: homeAfter },
  { route: assistantRoute, after: assistantAfter },
  { route: commsRoute, after: commsAfter },
  { route: detectionRoute, after: detectionAfter },
  { route: modelsRoute, after: modelsAfter },
  { route: aiRoute, after: aiAfter },
  { route: apiRoute, after: apiAfter },
] as const;

/** Vistas diferidas de F4 por ruta; el enrutador las suma a las de F2 y F3. */
export const F4_VIEWS = {
  ...homeViews,
  ...assistantViews,
  ...commsViews,
  ...detectionViews,
  ...modelsViews,
  ...aiViews,
  ...apiViews,
};
