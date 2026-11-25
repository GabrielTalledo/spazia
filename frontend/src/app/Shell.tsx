// Cáscara de la aplicación: cabecera, barra lateral y contenido; el documento no se desplaza, el contenido sí (SPEC-004 R11).
import { TriangleAlert } from "lucide-react";
import { useEffect, useState } from "react";
import { Navigate, Outlet, useLocation } from "react-router";
import { Button } from "../components/ui/Button";
import { EmptyState } from "../components/ui/EmptyState";
import { t } from "../i18n";
import { Header } from "./Header";
import { Sidebar } from "./Sidebar";
import { useMediaQuery } from "./useMediaQuery";
import { MeContext, useSessionLoader } from "./useSession";

export function Shell() {
  const { estado, reintentar } = useSessionLoader();
  const movil = useMediaQuery("(max-width: 767px)");
  // El menú móvil guarda la ruta en que se abrió: al navegar deja de coincidir y se cierra solo.
  const { pathname } = useLocation();
  const [abiertaEn, setAbiertaEn] = useState<string | null>(null);
  const abierta = abiertaEn === pathname;
  const setAbierta = (valor: boolean) => setAbiertaEn(valor ? pathname : null);

  useEffect(() => {
    if (!abierta) return;
    const cerrar = (evento: KeyboardEvent) => evento.key === "Escape" && setAbiertaEn(null);
    window.addEventListener("keydown", cerrar);
    return () => window.removeEventListener("keydown", cerrar);
  }, [abierta]);

  if (estado.status === "anonymous") return <Navigate to="/login" replace />;
  if (estado.status === "loading") {
    return (
      <div className="p-2" role="status" aria-live="polite">
        <div className="h-(--tile-h) rounded-card bg-sunken" />
        <span className="sr-only">{t("state.loading")}</span>
      </div>
    );
  }
  if (estado.status === "error") {
    return (
      <main className="p-2">
        <EmptyState
          icon={TriangleAlert}
          title={t("state.errorTitle")}
          hint={t("state.errorHint")}
          action={<Button onClick={reintentar}>{t("state.retry")}</Button>}
        />
      </main>
    );
  }
  return (
    <MeContext.Provider value={estado.me}>
      <div className="flex h-dvh flex-col bg-bg">
        <a href="#main" className="sr-only focus:not-sr-only focus:absolute focus:z-50 focus:bg-surface focus:p-2">
          {t("shell.skipToContent")}
        </a>
        <Header movil={movil} alAbrirMenu={() => setAbierta(true)} />
        <div className="flex min-h-0 flex-1">
          <Sidebar movil={movil} abierta={abierta} alCerrar={() => setAbierta(false)} />
          <main id="main" tabIndex={-1} className="min-w-0 flex-1 overflow-y-auto p-(--gap) outline-none">
            <div className="mx-auto w-full max-w-(--content-max)">
              <Outlet />
            </div>
          </main>
        </div>
      </div>
    </MeContext.Provider>
  );
}
