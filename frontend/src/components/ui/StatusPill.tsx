// Etiqueta de estado importada del MVP (`shared/ui/StatusPill.tsx`): normal, atención, alerta o sin dato sobre la insignia de
// Spazia y los semánticos; siempre con icono y texto, nunca solo color (WCAG 1.4.1).
import { CircleCheck, CircleDashed, OctagonAlert, TriangleAlert, type LucideIcon } from "lucide-react";
import type { ReactNode } from "react";
import { cn } from "../../lib/cn";
import { Badge, type BadgeTone } from "./Badge";

export type StatusTone = "ok" | "warn" | "alert" | "nodata";

const TONE: Record<StatusTone, { badge: BadgeTone; icon: LucideIcon }> = {
  ok: { badge: "ok", icon: CircleCheck },
  warn: { badge: "warn", icon: TriangleAlert },
  alert: { badge: "critical", icon: OctagonAlert },
  nodata: { badge: "nodata", icon: CircleDashed },
};

interface Props {
  tone: StatusTone;
  children: ReactNode;
  /** Sin icono se dibuja el punto de color de la insignia; el texto siempre va. */
  icon?: boolean;
  className?: string;
}

export function StatusPill({ tone, children, icon = true, className }: Props) {
  const { badge, icon: Icono } = TONE[tone];
  return (
    <Badge tone={badge} dot={!icon} className={cn("rounded-full", className)}>
      {icon ? <Icono aria-hidden="true" className="size-3" /> : null}
      {children}
    </Badge>
  );
}
