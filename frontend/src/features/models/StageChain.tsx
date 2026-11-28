// Cadena de etapas con estado en icono y texto: requisitos para aprobar y avance canario → resto (FE-64, FE-65).
// Base: el diagrama de la cadena de datos del MVP (estado/ChainDiagram), adaptado a los tokens y sin dependencia de animación.
import { Check, ChevronDown, ChevronRight, Clock, Loader, TriangleAlert, type LucideIcon } from "lucide-react";
import type { ReactNode } from "react";
import { cn } from "../../lib/cn";

export type StageTone = "ok" | "warn" | "critical" | "active" | "idle";

export interface Stage {
  id: string;
  title: string;
  state: string;
  tone: StageTone;
  detail?: ReactNode;
}

const ICON: Record<StageTone, LucideIcon> = {
  ok: Check,
  warn: TriangleAlert,
  critical: TriangleAlert,
  active: Loader,
  idle: Clock,
};
const BOX: Record<StageTone, string> = {
  ok: "border-ok",
  warn: "border-warn",
  critical: "border-critical",
  active: "border-accent",
  idle: "border-border",
};
const CHIP: Record<StageTone, string> = {
  ok: "bg-ok-bg text-ok-fg",
  warn: "bg-warn-bg text-warn-fg",
  critical: "bg-critical-bg text-critical-fg",
  active: "bg-accent-soft text-fg",
  idle: "bg-nodata-bg text-nodata-fg",
};

export function StageChain({ stages, label }: { stages: Stage[]; label: string }) {
  return (
    <ol aria-label={label} className="grid gap-3 sm:grid-cols-[repeat(auto-fit,minmax(112px,1fr))]">
      {stages.map((s, i) => {
        const Icono = ICON[s.tone];
        const ultima = i === stages.length - 1;
        return (
          <li
            key={s.id}
            data-tone={s.tone}
            aria-current={s.tone === "active" ? "step" : undefined}
            className={cn("relative grid min-w-0 content-start gap-1 rounded-inner border bg-surface p-2", BOX[s.tone])}
          >
            <span className="text-sm font-semibold text-fg">{s.title}</span>
            <span
              key={s.state}
              className={cn(
                "datum-flash inline-flex items-center gap-1 justify-self-start rounded-chip px-1.5 text-xs font-medium",
                CHIP[s.tone],
              )}
            >
              <Icono size={12} aria-hidden="true" />
              {s.state}
            </span>
            {s.detail ? <span className="text-xs break-words text-fg-2">{s.detail}</span> : null}
            {ultima ? null : (
              <>
                <span
                  aria-hidden="true"
                  className="absolute -bottom-3.5 left-1/2 z-10 flex size-4 -translate-x-1/2 items-center justify-center rounded-full border border-border bg-surface text-fg-3 sm:hidden"
                >
                  <ChevronDown size={12} />
                </span>
                <span
                  aria-hidden="true"
                  className="absolute top-1/2 -right-3.5 z-10 hidden size-4 -translate-y-1/2 items-center justify-center rounded-full border border-border bg-surface text-fg-3 sm:flex"
                >
                  <ChevronRight size={12} />
                </span>
              </>
            )}
          </li>
        );
      })}
    </ol>
  );
}
