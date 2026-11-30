// Selector de rango del historial de ocupación (FE-42, SPEC-008 R7): lo comparten el historial y el módulo unido de ocupación sin conteos.
import { t, type MessageKey } from "../../i18n";
import { cn } from "../../lib/cn";
import { RANGOS, type RangeId } from "./hooks/usePanelData";

export function RangeSelector({ range, onRange }: { range: RangeId; onRange: (r: RangeId) => void }) {
  return (
    <div role="group" aria-label={t("hist.range")} className="flex gap-1 overflow-x-auto">
      {(Object.keys(RANGOS) as RangeId[]).map((r) => (
        <button
          key={r}
          type="button"
          aria-pressed={r === range}
          onClick={() => onRange(r)}
          className={cn(
            "motion-fade h-(--control-h) shrink-0 rounded-control border px-2 text-sm",
            r === range
              ? "border-accent bg-accent-soft font-medium text-fg"
              : "border-border bg-surface text-fg-2 hover:bg-hover",
          )}
        >
          {t(`hist.range.${r}` as MessageKey)}
        </button>
      ))}
    </div>
  );
}
