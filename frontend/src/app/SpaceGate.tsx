// Guarda del espacio (SPEC-008 R1, R2, R13, FE-98): resuelve el slug de la URL, muestra esqueleto, error, vacío por rol o «no encontrada»;
// con `space=all` y dos o más espacios muestra la vista conjunta, que se descarga aparte; con uno solo redirige a ese espacio.
import { Building2, TriangleAlert } from "lucide-react";
import { lazy, Suspense, type ReactNode } from "react";
import { Link, Navigate, useSearchParams } from "react-router";
import { Button } from "../components/ui/Button";
import { EmptyState } from "../components/ui/EmptyState";
import { Skeleton } from "../components/ui/Skeleton";
import { t } from "../i18n";
import { NotFound } from "./RouteGate";
import { usePageTitle } from "./usePageTitle";
import { useMe } from "./useSession";
import { ActiveSpaceContext, ALL_SPACES, SPACE_PARAM, useSpaces } from "./useSpaces";

const SpacesPanel = lazy(() => import("../features/spaces/panel").then((m) => ({ default: m.SpacesPanel })));

/** Esqueleto con la forma del panel: título, fila de celdas y dos módulos (IUI-F0-05, sin salto de diseño). */
export function PanelSkeleton() {
  return (
    <div role="status" aria-live="polite" className="flex flex-col gap-(--gap)">
      <h1 className="sr-only">{t("route.panel")}</h1>
      <Skeleton className="h-8 w-64" />
      <div className="grid grid-cols-1 gap-(--gap) sm:grid-cols-3 xl:grid-cols-5">
        {Array.from({ length: 5 }, (_, i) => (
          <Skeleton key={i} className="h-11 sm:h-(--tile-h)" />
        ))}
      </div>
      <Skeleton className="h-64" />
      <Skeleton className="h-56" />
      <span className="sr-only">{t("state.loading")}</span>
    </div>
  );
}

function SinEspacios() {
  const { role } = useMe();
  const accion =
    role === "admin" ? (
      <Link
        to="/admin/spaces"
        className="inline-flex h-(--control-h) items-center rounded-control bg-accent px-3 text-base font-medium text-on-accent hover:bg-accent-hover"
      >
        {t("space.register")}
      </Link>
    ) : undefined;
  return (
    <>
      <h1 className="sr-only">{t("route.panel")}</h1>
      <EmptyState
        icon={Building2}
        title={t(`space.empty.${role}.title`)}
        hint={t(`space.empty.${role}.hint`)}
        action={accion}
      />
    </>
  );
}

export function SpaceGate({ children }: { children: ReactNode }) {
  const { espacios, status, refetch } = useSpaces();
  const [params] = useSearchParams();
  const slug = params.get(SPACE_PARAM);
  const activo = slug ? espacios.find((e) => e.slug === slug) : undefined;
  const todos = slug === ALL_SPACES && espacios.length > 1;
  const noEncontrado = status === "success" && espacios.length > 0 && Boolean(slug) && !activo && slug !== ALL_SPACES;
  usePageTitle(t(noEncontrado ? "state.notFound" : "route.panel"));

  if (status === "pending") return <PanelSkeleton />;
  if (status === "error") {
    return (
      <>
        <h1 className="sr-only">{t("route.panel")}</h1>
        <EmptyState
          icon={TriangleAlert}
          title={t("state.errorTitle")}
          hint={t("state.errorHint")}
          action={<Button onClick={() => void refetch()}>{t("state.retry")}</Button>}
        />
      </>
    );
  }
  if (espacios.length === 0) return <SinEspacios />;
  if (!slug) return <Navigate to={`?${SPACE_PARAM}=${encodeURIComponent(espacios[0].slug)}`} replace />;
  // Con un solo espacio no hay vista conjunta: «todos» equivale a ese espacio (defecto QA de F2).
  if (slug === ALL_SPACES && espacios.length === 1) {
    return <Navigate to={`?${SPACE_PARAM}=${encodeURIComponent(espacios[0].slug)}`} replace />;
  }
  if (todos) {
    return (
      <Suspense fallback={<PanelSkeleton />}>
        <SpacesPanel />
      </Suspense>
    );
  }
  if (!activo) return <NotFound />;
  return <ActiveSpaceContext.Provider value={activo}>{children}</ActiveSpaceContext.Provider>;
}
