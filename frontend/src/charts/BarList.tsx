// Barras horizontales con rótulo y cifra (conteos por estado o por día, comparación entre espacios; FE-46, FE-111).
// Es una lista legible por sí misma; la barra crece con `transform` (modos de movimiento) y «sin dato» no dibuja barra.
import { cn } from "../lib/cn";

export interface BarItem {
  key: string;
  label: string;
  value: number | null;
  display: string;
  highlight?: boolean;
}

export function BarList({ items, ariaLabel }: { items: BarItem[]; ariaLabel: string }) {
  const max = Math.max(0, ...items.map((i) => (i.value === null ? 0 : Math.abs(i.value))));
  return (
    <ul aria-label={ariaLabel} className="flex flex-col gap-1.5">
      {items.map((i) => {
        const frac = i.value === null || max === 0 ? 0 : Math.abs(i.value) / max;
        return (
          <li key={i.key} className="grid grid-cols-[minmax(6rem,10rem)_1fr_auto] items-center gap-2 text-sm">
            <span className={cn("truncate", i.highlight ? "font-medium text-fg" : "text-fg-2")} title={i.label}>
              {i.label}
            </span>
            <span aria-hidden="true" className="h-2 overflow-hidden rounded-chip bg-sunken">
              <span
                className={cn(
                  "block h-full w-full origin-left rounded-chip transition-transform duration-(--dur-fast) ease-spazia",
                  i.highlight ? "bg-accent" : "bg-(--series-1)",
                )}
                style={{ transform: `scaleX(${frac})` }}
              />
            </span>
            <span className={cn("num text-right", i.value === null ? "text-fg-3" : "text-fg")}>{i.display}</span>
          </li>
        );
      })}
    </ul>
  );
}
