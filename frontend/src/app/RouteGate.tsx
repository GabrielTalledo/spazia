// Guarda por rol (SPEC-004 R7, R8): una ruta no permitida o no construida se trata como inexistente en la interfaz.
import { Lock, SearchX, Inbox } from "lucide-react";
import type { ReactNode } from "react";
import { Link } from "react-router";
import { EmptyState } from "../components/ui/EmptyState";
import { t } from "../i18n";
import { canSee, type AppRoute } from "./routes";
import { useMe } from "./useSession";

const volver = (
  <Link to="/panel" className="text-base font-medium text-accent underline underline-offset-2">
    {t("state.backToPanel")}
  </Link>
);

export function NotFound() {
  return <EmptyState icon={SearchX} title={t("state.notFound")} hint={t("state.notFoundHint")} action={volver} />;
}

interface Props {
  route: AppRoute;
  children?: ReactNode;
}

export function RouteGate({ route, children }: Props) {
  const { role } = useMe();
  if (!canSee(route, role)) {
    return <EmptyState icon={Lock} title={t("state.notAllowed")} hint={t("state.notAllowedHint")} action={volver} />;
  }
  if (!route.built || !children) {
    return <EmptyState icon={Inbox} title={t("state.notReady")} hint={t("state.notReadyHint")} action={volver} />;
  }
  return <>{children}</>;
}
