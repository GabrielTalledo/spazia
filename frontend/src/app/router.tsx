// Enrutador (SPEC-005 §2.3): una ruta por entrada de la lista única; las rutas sin vista muestran el estado vacío de la guarda.
import type { ReactNode } from "react";
import { createBrowserRouter, Navigate } from "react-router";
import { PanelView } from "../routes/PanelView";
import { NotFound, RouteGate } from "./RouteGate";
import { SpaceGate } from "./SpaceGate";
import { ROUTES, firstRoute, type AppRoute } from "./routes";
import { Shell } from "./Shell";
import { useMe } from "./useSession";

/** Vistas ya construidas por ruta; la ausencia de entrada es la única señal de «sin vista». */
const VISTAS: Partial<Record<string, ReactNode>> = {
  "/panel": (
    <SpaceGate>
      <PanelView />
    </SpaceGate>
  ),
};

function Elemento({ route }: { route: AppRoute }) {
  return (
    <RouteGate route={route} ownTitle={route.path === "/panel"}>
      {VISTAS[route.path]}
    </RouteGate>
  );
}

function Inicio() {
  const { role } = useMe();
  return <Navigate to={firstRoute(role)} replace />;
}

export const router = createBrowserRouter([
  { path: "/login", lazy: async () => ({ Component: (await import("../routes/LoginView")).LoginView }) },
  {
    element: <Shell />,
    children: [
      { path: "/", element: <Inicio /> },
      ...ROUTES.filter((ruta) => ruta.path !== "/").map((ruta) => ({
        path: ruta.path,
        element: <Elemento route={ruta} />,
      })),
      { path: "*", element: <NotFound /> },
    ],
  },
]);
