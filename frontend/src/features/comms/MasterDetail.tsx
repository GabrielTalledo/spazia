// Lista y detalle a todo el ancho: el detalle va a la derecha y, mientras no se elige nada, el panel lo dice. Con `fit`
// cada módulo mide lo que su contenido y se puede añadir uno bajo el detalle (FE-28, FE-90, FE-96).
import type { LucideIcon } from "lucide-react";
import { useState, type ReactNode } from "react";
import { useMediaQuery } from "../../app/useMediaQuery";
import { EmptyState } from "../../components/ui/EmptyState";
import { cn } from "../../lib/cn";

const COLUMNS = "xl:grid-cols-[minmax(0,1fr)_minmax(360px,440px)]";
const STACK = "flex min-w-0 flex-col gap-(--gap)";

/**
 * Detalle por omisión desde `xl`: muestra el primer elemento sin escribir la dirección ni mover el foco. Se conserva
 * mientras no cambie `scope` (filtros o espacio) y, si la persona cierra el panel, no se vuelve a elegir.
 */
export function useDefaultDetail(chosen: string | null, first: string | undefined, scope = "") {
  const wide = useMediaQuery("(min-width: 80rem)");
  const [dismissed, setDismissed] = useState(false);
  const [pinned, setPinned] = useState<{ scope: string; id: string } | null>(null);
  const active = wide && !dismissed;
  if (active && !chosen && first && pinned?.scope !== scope) setPinned({ scope, id: first });
  const fallback = active && pinned?.scope === scope ? pinned.id : null;
  return { wide, shown: chosen ?? fallback, dismiss: () => setDismissed(true) };
}

export function MasterDetail({
  list,
  detail,
  detailKey,
  pick,
  fit,
  aside,
  columns = COLUMNS,
}: {
  list: ReactNode;
  detail: ReactNode;
  detailKey?: string;
  /** Sin `pick` no hay panel vacío (p. ej. cuando la lista aún no tiene nada que elegir). */
  pick?: { icon: LucideIcon; title: string; hint: string } | null;
  /** Ningún módulo se estira: cada vista decide cuál crece (`flex-1`). */
  fit?: boolean;
  /** Módulos de la columna derecha bajo el detalle; en pantallas angostas van después de la lista. */
  aside?: ReactNode;
  /** Proporción entre lista y detalle desde `xl`. */
  columns?: string;
}) {
  const panel = detail ? (
    <div
      key={detailKey}
      className={cn("motion-fade starting:translate-y-1 starting:opacity-0", STACK, !fit && "*:last:flex-1")}
    >
      {detail}
    </div>
  ) : pick ? (
    <div className={cn("max-xl:hidden", !fit && "*:h-full")}>
      <EmptyState icon={pick.icon} title={pick.title} hint={pick.hint} />
    </div>
  ) : null;

  return (
    <div className={cn("grid gap-(--gap) max-xl:items-start lg:flex-1", fit && !panel && !aside ? null : columns)}>
      <div className={cn(fit ? STACK : "flex min-w-0 flex-col *:flex-1", detail ? "max-xl:order-2" : null)}>{list}</div>
      {aside ? (
        <div className={cn(STACK, "max-xl:contents")}>
          {panel}
          <div className={cn(STACK, "max-xl:order-3 xl:flex-1")}>{aside}</div>
        </div>
      ) : (
        panel
      )}
    </div>
  );
}
