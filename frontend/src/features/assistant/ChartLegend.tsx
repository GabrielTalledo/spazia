// Leyenda de las series de un gráfico del asistente (FE-110): con `onToggle` oculta o muestra cada serie; sin él solo
// nombra los colores. Con una serie no se dibuja: el título ya la nombra.
import { t } from "../../i18n";
import { cn } from "../../lib/cn";

const SERIES_TOKENS = 6;
export const seriesToken = (i: number) => `--series-${(i % SERIES_TOKENS) + 1}`;
export const seriesColor = (i: number) => `var(${seriesToken(i)})`;

interface Props {
  names: string[];
  hidden?: ReadonlySet<number>;
  onToggle?: (index: number) => void;
}

export function ChartLegend({ names, hidden, onToggle }: Props) {
  if (names.length < 2) return null;
  const swatch = (i: number) => (
    <span aria-hidden="true" className="size-2 shrink-0 rounded-full" style={{ background: seriesColor(i) }} />
  );
  return (
    <ul aria-label={t("assistant.chart.legend")} className="flex flex-wrap gap-1 text-xs text-fg-2">
      {names.map((name, i) => (
        <li key={i} className="flex">
          {onToggle ? (
            <button
              type="button"
              aria-pressed={!hidden?.has(i)}
              onClick={() => onToggle(i)}
              className={cn(
                "flex min-h-6 items-center gap-1 rounded-chip border border-border px-2 hover:bg-sunken",
                "focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-accent",
                hidden?.has(i) && "border-dashed text-fg-3 line-through",
              )}
            >
              {swatch(i)}
              {name}
            </button>
          ) : (
            <span className="flex items-center gap-1 pr-2">
              {swatch(i)}
              {name}
            </span>
          )}
        </li>
      ))}
    </ul>
  );
}
