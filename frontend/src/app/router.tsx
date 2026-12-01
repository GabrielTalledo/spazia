// Enrutador (SPEC-005 §2.3): una ruta por entrada de la lista única; las rutas sin vista muestran el estado vacío de la guarda.
import { lazy, Suspense, type ComponentType, type ReactNode } from "react";
import { Navigate, Route, Routes } from "react-router";
import { Skeleton } from "../components/ui/Skeleton";
import { adminViews } from "../features/admin/routes";
import { alarmPerformanceViews } from "../features/alarm-performance/routes";
import { devicesViews } from "../features/devices/routes";
import { alertsViews } from "../features/alerts/routes";
import { bookingsViews } from "../features/bookings/routes";
import { identityViews } from "../features/identity/routes";
import { mapViews } from "../features/map/routes";
import { recommendationsViews } from "../features/recommendations/routes";
import { spacesViews } from "../features/spaces/routes";
import { statsViews } from "../features/stats/routes";
import { reportsViews } from "../features/reports/routes";
import { tasksViews } from "../features/tasks/routes";
import { notificationsViews } from "../features/notifications/routes";
import { auditViews } from "../features/audit/routes";
import { opsViews } from "../features/ops/routes";
import { F4_VIEWS } from "./f4Routes";
import { F5_VIEWS } from "./f5Routes";
import { useDateTimeFormat } from "../lib/datetime";
import { PanelView } from "../routes/PanelView";
import { NotFound, RouteGate } from "./RouteGate";
import { SpaceGate } from "./SpaceGate";
import { LINK_ALIASES, ROUTES, firstRoute, type AppRoute } from "./routes";
import { Shell } from "./Shell";
import { useMe } from "./useSession";

/** La consola de dispositivos se descarga solo al entrar (no suma al paquete inicial, SPEC-004 §2.12). */
const DevicesView = lazy(() => import("../features/devices/DevicesView"));

/** La vista se vuelve a pintar al cambiar el formato de hora o de fecha, sin recargar ni perder su estado (FE-95). */
function ConFormato({ Vista }: { Vista: ComponentType }) {
  useDateTimeFormat();
  return <Vista />;
}

function Panel() {
  useDateTimeFormat();
  return (
    <SpaceGate>
      <PanelView />
    </SpaceGate>
  );
}

/** Vistas que declaran las *features* de F2 (cada una en su `routes.ts`), cargadas solo al entrar. */
const DIFERIDAS: Partial<Record<string, ReactNode>> = Object.fromEntries(
  Object.entries({
    ...identityViews,
    ...adminViews,
    ...devicesViews,
    ...spacesViews,
    ...mapViews,
    ...alertsViews,
    ...alarmPerformanceViews,
    ...recommendationsViews,
    ...bookingsViews,
    ...statsViews,
    ...reportsViews,
    ...tasksViews,
    ...notificationsViews,
    ...auditViews,
    ...opsViews,
    ...F4_VIEWS,
    ...F5_VIEWS,
  }).flatMap(([ruta, cargar]) => {
    if (!cargar) return [];
    const Vista = lazy(cargar);
    return [
      [
        ruta,
        <Suspense key={ruta} fallback={<Skeleton className="h-64" />}>
          <ConFormato Vista={Vista} />
        </Suspense>,
      ],
    ];
  }),
);

/** Vistas ya construidas por ruta; la ausencia de entrada es la única señal de «sin vista». */
const VISTAS: Partial<Record<string, ReactNode>> = {
  ...DIFERIDAS,
  "/panel": <Panel />,
  "/ops/devices": (
    <Suspense fallback={<Skeleton className="h-64" />}>
      <ConFormato Vista={DevicesView} />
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

/** «/» muestra el tablero de bienvenida cuando está construido; si no, lleva a la primera vista del rol. */
const RUTA_INICIO = ROUTES.find((ruta) => ruta.path === "/");
const INICIO = RUTA_INICIO?.built && VISTAS["/"] ? <Elemento route={RUTA_INICIO} /> : <Inicio />;

/** El ingreso es público y no comparte la cáscara: se descarga solo al visitarlo. */
const LoginView = lazy(async () => ({ default: (await import("../routes/LoginView")).LoginView }));

/** La baja de correos es pública (enlace del correo, RFC 8058) y tampoco usa la cáscara. */
const UnsubscribeView = lazy(() => import("../features/unsubscribe/UnsubscribeView"));

/** Rutas declarativas: la aplicación no usa cargadores ni acciones, así que el enrutador de datos no suma al paquete. */
export function AppRoutes() {
  return (
    <Routes>
      <Route
        path="/login"
        element={
          <Suspense fallback={null}>
            <LoginView />
          </Suspense>
        }
      />
      <Route
        path="/email/unsubscribe"
        element={
          <Suspense fallback={null}>
            <UnsubscribeView />
          </Suspense>
        }
      />
      <Route element={<Shell />}>
        <Route path="/" element={INICIO} />
        {Object.entries(LINK_ALIASES).map(([enlace, destino]) => (
          <Route key={enlace} path={enlace} element={<Navigate to={destino} replace />} />
        ))}
        {ROUTES.filter((ruta) => ruta.path !== "/").map((ruta) => (
          <Route
            key={ruta.path}
            // La ficha comparte ruta con la lista (parámetro opcional) para no perder filtros al abrirla.
            path={ruta.path === "/ops/devices" ? "/ops/devices/:nodeId?" : ruta.path}
            element={<Elemento route={ruta} />}
          />
        ))}
        <Route path="*" element={<NotFound />} />
      </Route>
    </Routes>
  );
}
