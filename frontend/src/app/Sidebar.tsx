// Barra lateral (SPEC-004 §2.9): una sola lista de rutas, solo lo construido y permitido al rol; en móvil es un panel superpuesto.
import { X } from "lucide-react";
import { useEffect, useRef } from "react";
import { NavLink } from "react-router";
import { Button } from "../components/ui/Button";
import { t } from "../i18n";
import { cn } from "../lib/cn";
import { ICONS } from "./icons";
import { GROUP_LABEL, menuFor, type Group } from "./routes";
import { useMe } from "./useSession";

const ORDEN: Group[] = ["main", "operations", "admin", "account"];

interface Props {
  movil: boolean;
  abierta: boolean;
  /** `alNavegar` cierra tras elegir un destino y lleva el foco al contenido. */
  alCerrar: () => void;
  alNavegar: () => void;
}

export function Sidebar({ movil, abierta, alCerrar, alNavegar }: Props) {
  const cerrarRef = useRef<HTMLButtonElement>(null);
  useEffect(() => {
    if (movil && abierta) cerrarRef.current?.focus();
  }, [movil, abierta]);
  const { role } = useMe();
  const entradas = menuFor(role);
  // Cerrado en móvil: fuera de pantalla, inerte (sin foco ni lector) y sin desplazamiento propio; abierto, la lista larga
  // de enlaces del administrador desplaza solo dentro del cajón.
  const cerradaMovil = movil && !abierta;
  const posicion = abierta ? "translate-x-0" : "-translate-x-full";
  return (
    <>
      {movil && abierta ? <div className="fixed inset-0 z-30 bg-scrim" onClick={alCerrar} aria-hidden="true" /> : null}
      <aside
        inert={cerradaMovil}
        role={movil && abierta ? "dialog" : undefined}
        aria-modal={movil && abierta ? true : undefined}
        aria-label={movil && abierta ? t("shell.menu") : undefined}
        className={cn(
          "flex shrink-0 flex-col border-r border-border bg-bg",
          cerradaMovil ? "overflow-hidden" : "overflow-y-auto overscroll-contain",
          movil
            ? cn("fixed inset-y-0 left-0 z-40 w-56 motion-fade", posicion, abierta && "shadow-overlay")
            : "w-(--sidebar-w)",
        )}
      >
        {movil ? (
          <div className="flex justify-end p-2 pb-0">
            <Button ref={cerrarRef} variant="ghost" size="icon" onClick={alCerrar} aria-label={t("shell.closeMenu")}>
              <X size={16} aria-hidden="true" />
            </Button>
          </div>
        ) : null}
        <nav aria-label={t("shell.mainNav")} className="flex flex-col gap-3 p-2 pt-3">
          {ORDEN.map((grupo) => {
            const del = entradas.filter((ruta) => ruta.group === grupo);
            if (del.length === 0) return null;
            return (
              <div key={grupo} className="flex flex-col gap-1">
                <p className="px-2 text-xs font-medium text-fg-3 md:in-data-[sidebar-state=collapsed]:sr-only">
                  {t(GROUP_LABEL[grupo])}
                </p>
                {del.map((ruta) => {
                  const Icono = ICONS[ruta.icon];
                  return (
                    <NavLink
                      key={ruta.path}
                      to={ruta.path}
                      onClick={alNavegar}
                      title={t(ruta.label)}
                      className={({ isActive }) =>
                        cn(
                          "flex h-(--row-h) min-w-6 items-center gap-2 rounded-control border-l-2 px-2 text-base text-fg-2 hover:bg-hover",
                          isActive ? "border-accent bg-accent-soft font-medium text-fg" : "border-transparent",
                        )
                      }
                    >
                      <Icono size={16} aria-hidden="true" className="shrink-0" />
                      <span className="truncate md:in-data-[sidebar-state=collapsed]:sr-only">{t(ruta.label)}</span>
                    </NavLink>
                  );
                })}
              </div>
            );
          })}
        </nav>
      </aside>
    </>
  );
}
