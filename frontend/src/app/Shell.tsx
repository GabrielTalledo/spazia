// Cáscara de la aplicación: cabecera, barra lateral y contenido; el documento no se desplaza, el contenido sí (SPEC-004 R11).
// Con sesión monta la caché por clase de dato y el flujo en vivo (ADR-0008); el menú móvil gestiona el foco (IUI-F0-02).
import { QueryClientProvider } from "@tanstack/react-query";
import { TriangleAlert } from "lucide-react";
import { useEffect, useRef, useState } from "react";
import { Navigate, Outlet, useLocation } from "react-router";
import { createQueryClient } from "../api/queries";
import { Button } from "../components/ui/Button";
import { EmptyState } from "../components/ui/EmptyState";
import { Skeleton } from "../components/ui/Skeleton";
import { t } from "../i18n";
import { LiveProvider } from "../live/LiveProvider";
import { TopNotice } from "./ConnectionStatus";
import { Header } from "./Header";
import { Sidebar } from "./Sidebar";
import { useFocusHeading } from "./useFocusHeading";
import { useMediaQuery } from "./useMediaQuery";
import { forgetReturn, missingQuery } from "./returnTo";
import { loginPath } from "./routes";
import { MeContext, RenameContext, useSessionLoader } from "./useSession";

/** Esqueleto de la cáscara mientras se lee la sesión: cabecera, barra y un módulo (IUI-F0-05). */
function ShellSkeleton() {
  return (
    <div role="status" aria-live="polite" className="flex h-dvh flex-col bg-bg">
      <div className="h-(--header-h) shrink-0 border-b border-border bg-surface" />
      <div className="flex min-h-0 flex-1">
        <div className="hidden w-(--sidebar-w) shrink-0 border-r border-border md:block" />
        <div className="flex flex-1 flex-col gap-(--gap) p-(--gap)">
          <Skeleton className="h-8 w-64" />
          <Skeleton className="h-(--tile-h)" />
          <Skeleton className="h-64" />
        </div>
      </div>
      <span className="sr-only">{t("state.loading")}</span>
    </div>
  );
}

export function Shell() {
  const { estado, reintentar } = useSessionLoader();
  const [queryClient] = useState(createQueryClient);
  const [nombre, setNombre] = useState<string | null>(null);
  const movil = useMediaQuery("(max-width: 767px)");
  // El menú móvil guarda la ruta en que se abrió: al navegar deja de coincidir y se cierra solo.
  const { pathname, search } = useLocation();
  const [abiertaEn, setAbiertaEn] = useState<string | null>(null);
  const abierta = abiertaEn === pathname;
  const menuRef = useRef<HTMLButtonElement>(null);
  const setAbierta = (valor: boolean) => setAbiertaEn(valor ? pathname : null);
  /** Cierra y devuelve el foco al botón que lo abrió, o al contenido si se eligió un destino. */
  const cerrar = (aContenido = false) => {
    setAbiertaEn(null);
    requestAnimationFrame(() => (aContenido ? document.getElementById("main") : menuRef.current)?.focus());
  };

  useFocusHeading(pathname);

  useEffect(() => {
    if (!abierta) return;
    const alTeclear = (evento: KeyboardEvent) => evento.key === "Escape" && cerrar();
    window.addEventListener("keydown", alTeclear);
    return () => window.removeEventListener("keydown", alTeclear);
  });

  // El destino pendiente del ingreso se usa una sola vez, ya con sesión.
  const conSesion = estado.status !== "anonymous" && estado.status !== "loading" && estado.status !== "error";
  const pendiente = conSesion ? missingQuery(pathname, search) : null;
  useEffect(() => {
    if (conSesion) forgetReturn();
  }, [conSesion]);

  if (estado.status === "anonymous") return <Navigate to={loginPath(pathname + search, estado.ended)} replace />;
  if (estado.status === "loading") return <ShellSkeleton />;
  if (pendiente) return <Navigate to={pendiente} replace />;
  if (estado.status === "error") {
    return (
      <div className="flex h-dvh flex-col bg-bg">
        <header className="flex h-(--header-h) shrink-0 items-center gap-2 border-b border-border bg-surface px-(--gap)">
          <span aria-hidden="true" className="inline-block size-3 rounded-chip bg-accent" />
          <span className="font-display text-title font-semibold text-fg">{t("app.name")}</span>
        </header>
        <main className="flex flex-1 items-center justify-center p-(--gap)">
          <EmptyState
            icon={TriangleAlert}
            title={t("state.serviceTitle")}
            hint={t("state.serviceHint")}
            action={<Button onClick={reintentar}>{t("state.retry")}</Button>}
          />
        </main>
      </div>
    );
  }
  const bloqueada = movil && abierta;
  return (
    <MeContext.Provider value={nombre ? { ...estado.me, display_name: nombre } : estado.me}>
      <RenameContext.Provider value={setNombre}>
        <QueryClientProvider client={queryClient}>
          <LiveProvider>
            <div className="flex h-dvh flex-col bg-bg">
              <a
                href="#main"
                className="sr-only focus:not-sr-only focus:fixed focus:top-2 focus:left-2 focus:z-50 focus:rounded-control focus:border focus:border-border-strong focus:bg-surface focus:px-3 focus:py-2 focus:text-base focus:font-medium focus:text-fg focus:shadow-overlay"
              >
                {t("shell.skipToContent")}
              </a>
              <Header movil={movil} alAbrirMenu={() => setAbierta(true)} menuRef={menuRef} bloqueada={bloqueada} />
              <div inert={bloqueada} className="contents">
                <TopNotice />
              </div>
              <div className="flex min-h-0 flex-1">
                <Sidebar movil={movil} abierta={abierta} alCerrar={() => cerrar()} alNavegar={() => cerrar(true)} />
                <main
                  id="main"
                  tabIndex={-1}
                  inert={bloqueada}
                  className="relative min-w-0 flex-1 overflow-y-auto p-(--gap) outline-none"
                >
                  <div className="mx-auto h-full w-full max-w-(--content-max)">
                    <Outlet />
                  </div>
                </main>
              </div>
            </div>
          </LiveProvider>
        </QueryClientProvider>
      </RenameContext.Provider>
    </MeContext.Provider>
  );
}
