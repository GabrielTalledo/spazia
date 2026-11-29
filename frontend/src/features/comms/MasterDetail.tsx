// Disposición de lista y detalle lateral de las vistas de F5; en pantallas angostas el detalle abierto va primero.
// Base: la rejilla de la pestaña «Avisos» (FE-31, FE-34, FE-38, FE-90).
import type { LucideIcon } from "lucide-react";
import type { ReactNode } from "react";
import { EmptyState } from "../../components/ui/EmptyState";
import { cn } from "../../lib/cn";

export function MasterDetail({
  list,
  detail,
  detailKey,
  pick,
}: {
  list: ReactNode;
  /** Panel abierto o `null`; sin panel se muestra la invitación `pick`, si la hay. */
  detail: ReactNode;
  detailKey?: string;
  pick?: { icon: LucideIcon; title: string; hint: string } | null;
}) {
  return (
    <div className="grid gap-(--gap) max-xl:items-start lg:flex-1 xl:grid-cols-[minmax(0,1fr)_minmax(360px,440px)]">
      <div className={cn("flex min-w-0 flex-col *:flex-1", detail ? "max-xl:order-2" : null)}>{list}</div>
      {detail ? (
        <div
          key={detailKey}
          className="motion-fade flex min-w-0 flex-col gap-(--gap) *:last:flex-1 starting:translate-y-1 starting:opacity-0"
        >
          {detail}
        </div>
      ) : pick ? (
        <div className="max-xl:hidden *:h-full">
          <EmptyState icon={pick.icon} title={pick.title} hint={pick.hint} />
        </div>
      ) : null}
    </div>
  );
}
