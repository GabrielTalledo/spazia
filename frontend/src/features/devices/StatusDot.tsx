// Punto de estado del nodo con su palabra: el color nunca es la única señal (importado del MVP y adaptado a tokens y catálogo).
import { cn } from "../../lib/cn";
import { t } from "../../i18n";
import { linkState, type LinkTone } from "./model";
import type { DeviceNode } from "./api";

const DOT: Record<LinkTone, string> = { ok: "bg-ok", critical: "bg-critical", nodata: "bg-nodata" };
const TEXT: Record<LinkTone, string> = { ok: "text-ok-fg", critical: "text-critical-fg", nodata: "text-nodata-fg" };

export function StatusDot({
  node,
  className,
  compact = false,
}: {
  node: DeviceNode;
  className?: string;
  compact?: boolean;
}) {
  const estado = linkState(node);
  return (
    <span
      title={compact ? t(estado.key) : undefined}
      className={cn("inline-flex items-center gap-1.5 whitespace-nowrap", TEXT[estado.tone], className)}
    >
      <span
        aria-hidden="true"
        className={cn(
          "size-2 shrink-0 rounded-full",
          DOT[estado.tone],
          estado.key === "devices.state.quarantined" && "ring-1 ring-nodata ring-offset-1 ring-offset-surface",
        )}
      />
      <span className={cn("text-sm font-medium", compact && "sr-only")}>{t(estado.key)}</span>
    </span>
  );
}
