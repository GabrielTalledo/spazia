// Guarda por rol (SPEC-004 R7, R8; IUI-F0-03): una ruta no permitida se trata como inexistente, con el mismo contenido y título que una ruta que no existe.
import { Inbox, SearchX } from "lucide-react";
import type { ReactNode } from "react";
import { Link } from "react-router";
import { EmptyState } from "../components/ui/EmptyState";
import { t } from "../i18n";
import { canSee, type AppRoute } from "./routes";
import { usePageTitle } from "./usePageTitle";
import { useMe } from "./useSession";

const volver = (
  <Link to="/panel" className="text-base font-medium text-accent underline underline-offset-2">
    {t("state.backToPanel")}
  </Link>
);

/** Fija el título del documento (IUI-F0-09) sin condicionar ganchos en quien la usa. */
export function PageTitle({ text }: { text: string }) {
  usePageTitle(text);
  return null;
}

export function NotFound() {
  return (
    <>
      <PageTitle text={t("state.notFound")} />
      <EmptyState icon={SearchX} title={t("state.notFound")} hint={t("state.notFoundHint")} action={volver} />
    </>
  );
}

interface Props {
  route: AppRoute;
  children?: ReactNode;
  /** La vista pone su propio título (el panel lo toma del espacio resuelto). */
  ownTitle?: boolean;
}

export function RouteGate({ route, children, ownTitle = false }: Props) {
  const { role } = useMe();
  if (!canSee(route, role)) return <NotFound />;
  // La vista registrada (router.tsx) es la señal de «construida»; `built` solo marca la lista de navegación.
  if (!children) {
    return (
      <>
        <PageTitle text={t(route.label)} />
        <EmptyState icon={Inbox} title={t("state.notReady")} hint={t("state.notReadyHint")} action={volver} />
      </>
    );
  }
  return (
    <>
      {ownTitle ? null : <PageTitle text={t(route.label)} />}
      {children}
    </>
  );
}
