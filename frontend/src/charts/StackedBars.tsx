// Barras apiladas en SVG ligero (tiempo por categoría de cada día). Un día sin dato queda vacío y marcado con un guion,
// nunca como cero (INV-03). Comparte el cursor de su grupo con los demás gráficos.
import { CursorArea, type CursorProps } from "./CursorArea";

export interface StackedItem {
  label: string;
  /** Nulo: sin dato. */
  segments: { value: number; color: string }[] | null;
}

interface Props extends CursorProps {
  items: StackedItem[];
  ariaLabel: string;
  height?: number;
  formatValue: (v: number) => string;
}

const W = 420;
const PAD = { l: 52, r: 8, t: 8, b: 22 };

/** Marca de un periodo sin dato. */
const GAP = "–";

export function StackedBars({ items, ariaLabel, height = 180, formatValue, ...cursor }: Props) {
  const totals = items.map((i) => (i.segments ?? []).reduce((s, x) => s + x.value, 0));
  const top = Math.max(...totals, 0) || 1;
  const n = Math.max(items.length, 1);
  const slot = (W - PAD.l - PAD.r) / n;
  const bar = Math.max(slot * 0.68, 2);
  const h = (v: number) => ((height - PAD.t - PAD.b) * v) / top;
  const base = height - PAD.b;
  const every = Math.ceil(n / 8);

  return (
    <CursorArea n={n} width={W} left={PAD.l} right={PAD.r} label={ariaLabel} {...cursor}>
      <svg viewBox={`0 0 ${W} ${height}`} role="img" aria-label={ariaLabel} className="h-auto w-full">
        {[0, top / 2, top].map((v) => (
          <g key={v}>
            <line x1={PAD.l} x2={W - PAD.r} y1={base - h(v)} y2={base - h(v)} stroke="var(--grid)" />
            <text x={PAD.l - 6} y={base - h(v) + 4} textAnchor="end" className="num fill-fg-3 text-[11px]">
              {formatValue(v)}
            </text>
          </g>
        ))}
        {typeof cursor.active === "number" && cursor.active < n && (
          <rect x={PAD.l + slot * cursor.active} y={PAD.t} width={slot} height={base - PAD.t} fill="var(--hover)" />
        )}
        {items.map((item, i) => {
          const x = PAD.l + slot * i + (slot - bar) / 2;
          let y = base;
          return (
            <g key={item.label}>
              {item.segments === null ? (
                <text x={x + bar / 2} y={base - 4} textAnchor="middle" className="fill-fg-3 text-[11px]">
                  {GAP}
                </text>
              ) : (
                item.segments.map((s, k) => {
                  y -= h(s.value);
                  return <rect key={k} x={x} y={y} width={bar} height={h(s.value)} fill={s.color} />;
                })
              )}
              {i % every === 0 && (
                <text x={x + bar / 2} y={height - 6} textAnchor="middle" className="num fill-fg-3 text-[11px]">
                  {item.label}
                </text>
              )}
            </g>
          );
        })}
      </svg>
    </CursorArea>
  );
}
