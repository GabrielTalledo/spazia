// Enrutador (SPEC-005 §2.3): una ruta por entrada de la lista única; las rutas sin vista muestran el estado vacío de la guarda.
import { lazy, Suspense, type ReactNode } from "react";
import { createBrowserRouter, Navigate } from "react-router";
import { Skeleton } from "../components/ui/Skeleton";
import { adminViews } from "../features/admin/routes";
import { alertsViews } from "../features/alerts/routes";
import { bookingsViews } from "../features/bookings/routes";
import { identityViews } from "../features/identity/routes";
import { mapViews } from "../features/map/routes";
import { recommendationsViews } from "../features/recommendations/routes";
import { spacesViews } from "../features/spaces/routes";
import { PanelView } from "../routes/PanelView";
import { NotFound, RouteGate } from "./RouteGate";
import { SpaceGate } from "./SpaceGate";
import { ROUTES, firstRoute, type AppRoute } from "./routes";
import { Shell } from "./Shell";
import { useMe } from "./useSession";

/** La consola de dispositivos se descarga solo al entrar (no suma al paquete inicial, SPEC-004 §2.12). */
const DevicesView = lazy(() => import("../features/devices/DevicesView"));

/** Vistas que declaran las *features* de F2 (cada una en su `routes.ts`), cargadas solo al entrar. */
const DIFERIDAS: Partial<Record<string, ReactNode>> = Object.fromEntries(
  Object.entries({
    ...identityViews,
    ...adminViews,
    ...spacesViews,
    ...mapViews,
    ...alertsViews,
    ...recommendationsViews,
    ...bookingsViews,
  }).flatMap(([ruta, cargar]) => {
    if (!cargar) return [];
    const Vista = lazy(cargar);
    return [
      [
        ruta,
        <Suspense key={ruta} fallback={<Skeleton className="h-64" />}>
          <Vista />
        </Suspense>,
      ],
    ];
  }),
);

/** Vistas ya construidas por ruta; la ausencia de entrada es la única señal de «sin vista». */
const VISTAS: Partial<Record<string, ReactNode>> = {
  ...DIFERIDAS,
  "/panel": (
    <SpaceGate>
      <PanelView />
    </SpaceGate>
  ),
  "/ops/devices": (
    <Suspense fallback={<Skeleton className="h-64" />}>
      <DevicesView />
    </Suspense>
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
        // La ficha comparte ruta con la lista (parámetro opcional) para no perder filtros al abrirla.
        path: ruta.path === "/ops/devices" ? "/ops/devices/:nodeId?" : ruta.path,
        element: <Elemento route={ruta} />,
      })),
      { path: "*", element: <NotFound /> },
    ],
  },
]);
