// Cambio de vista de la consola de dispositivos (FE-59, FE-60): la lista de nodos o la salud y los modos de la flota.
// Son enlaces con dirección propia (`?vista=flota`), así se pueden compartir y volver atrás.
import { Link } from "react-router";
import { t } from "../../i18n";
import { cn } from "../../lib/cn";

export function ViewSwitch({ health }: { health: boolean }) {
  const opciones = [
    { activa: !health, search: "", texto: t("fleetOps.view.nodes") },
    { activa: health, search: "?vista=flota", texto: t("fleetOps.view.health") },
  ];
  return (
    <nav aria-label={t("fleetOps.view.label")} className="inline-flex gap-0.5 rounded-control bg-sunken p-0.5">
      {opciones.map((o) => (
        <Link
          key={o.search}
          to={{ search: o.search }}
          aria-current={o.activa ? "page" : undefined}
          className={cn(
            "inline-flex h-[calc(var(--control-h)-4px)] min-h-6 items-center rounded-inner px-2 text-sm font-medium transition-colors duration-(--dur-fast)",
            o.activa ? "bg-raised text-fg shadow-card" : "text-fg-2 hover:text-fg",
          )}
        >
          {o.texto}
        </Link>
      ))}
    </nav>
  );
}
