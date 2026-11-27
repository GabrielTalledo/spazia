// Mapa de calor día de la semana × hora (FE-76) con la mediana de cada celda: celda pico marcada, «sin dato» con borde
// punteado (nunca como cero), lectura de la celda con cursor o flechas en una región viva. Base: MapaCalor del MVP.
import { useId, useState, type KeyboardEvent } from "react";
import { cn } from "../lib/cn";

/** Escala secuencial con el primer color de series sobre la superficie, sin degradados decorativos. */
export const heatFill = (x: number) =>
  `color-mix(in oklab, var(--series-1) ${Math.round(12 + Math.min(1, Math.max(0, x)) * 78)}%, var(--surface))`;

type Cell = { row: number; hour: number };

interface Props {
  hours: number[];
  rows: (number | null)[][];
  rowLabels: string[];
  rowTitles: string[];
  intensity: (v: number) => number;
  peak: Cell | null;
  ariaLabel: string;
  describe: (row: number, hour: number, value: number | null) => string;
  legend: { low: string; high: string; noData: string };
}

const PASOS: Record<string, [number, number]> = {
  ArrowRight: [0, 1],
  ArrowLeft: [0, -1],
  ArrowDown: [1, 0],
  ArrowUp: [-1, 0],
};

export function Heatmap({ hours, rows, rowLabels, rowTitles, intensity, peak, ariaLabel, describe, legend }: Props) {
  const [foco, setFoco] = useState<Cell | null>(null);
  const id = useId();
  const actual = foco ?? peak;
  const lectura = actual ? describe(actual.row, actual.hour, rows[actual.row]?.[actual.hour] ?? null) : "";

  const mover = (e: KeyboardEvent) => {
    const d = PASOS[e.key];
    if (!d) return;
    e.preventDefault();
    const base = actual ?? { row: 0, hour: hours[0] };
    const i = Math.min(hours.length - 1, Math.max(0, hours.indexOf(base.hour) + d[1]));
    setFoco({ row: Math.min(rows.length - 1, Math.max(0, base.row + d[0])), hour: hours[i] });
  };

  return (
    <div className="flex flex-col gap-2">
      <div
        role="group"
        aria-label={ariaLabel}
        aria-describedby={id}
        tabIndex={0}
        onKeyDown={mover}
        onMouseLeave={() => setFoco(null)}
        className="overflow-x-auto rounded-inner p-1 focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-accent"
      >
        <div
          aria-hidden="true"
          className="grid min-w-[34rem] gap-0.5"
          style={{ gridTemplateColumns: `2.75rem repeat(${hours.length}, minmax(0, 1fr))` }}
        >
          <span />
          {hours.map((h) => (
            <span key={h} className="num text-center text-xs text-fg-3">
              {h % 3 === 0 ? h : ""}
            </span>
          ))}
          {rows.map((fila, r) => [
            <span key={`l${r}`} title={rowTitles[r]} className="flex items-center text-xs text-fg-2">
              {rowLabels[r]}
            </span>,
            ...hours.map((h) => {
              const v = fila[h] ?? null;
              const esPico = peak?.row === r && peak.hour === h;
              const enfocada = foco?.row === r && foco.hour === h;
              return (
                <span
                  key={`${r}-${h}`}
                  onMouseEnter={() => setFoco({ row: r, hour: h })}
                  className={cn(
                    "relative h-6 rounded-[3px] transition-transform duration-(--dur-fast) ease-spazia",
                    v === null && "border border-dashed border-border-strong bg-sunken",
                    esPico && "ring-2 ring-fg",
                    enfocada && "z-10 ring-2 ring-accent motion-safe:scale-110",
                  )}
                  style={v === null ? undefined : { background: heatFill(intensity(v)) }}
                />
              );
            }),
          ])}
        </div>
      </div>
      <div className="flex flex-wrap items-center justify-between gap-2 text-xs">
        <p id={id} aria-live="polite" className="num min-h-4 text-fg">
          {lectura}
        </p>
        <div className="flex items-center gap-1 text-fg-2" aria-hidden="true">
          <span>{legend.low}</span>
          {[0, 0.25, 0.5, 0.75, 1].map((x) => (
            <span key={x} className="h-2.5 w-4 rounded-[2px]" style={{ background: heatFill(x) }} />
          ))}
          <span>{legend.high}</span>
          <span className="ml-2 h-2.5 w-4 rounded-[2px] border border-dashed border-border-strong bg-sunken" />
          <span>{legend.noData}</span>
        </div>
      </div>
    </div>
  );
}
