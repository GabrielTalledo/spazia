// Banda P10–P90 con la mediana sobre categorías ordenadas (hora, día o semana; FE-76) en SVG ligero: los huecos sin dato
// cortan la línea en lugar de unirse (INV-03). La tabla «Ver datos» la pone quien lo usa. Base: PerfilHorario del MVP.
interface Point {
  label: string;
  p10: number | null;
  p50: number | null;
  p90: number | null;
}

interface Props {
  points: Point[];
  ariaLabel: string;
  height?: number;
  formatValue: (v: number) => string;
}

const W = 640;
const PAD = { l: 44, r: 8, t: 8, b: 22 };

/** Tramos consecutivos con valor, para no unir puntos separados por un hueco. */
function tramos<T>(xs: T[], ok: (x: T) => boolean): T[][] {
  const out: T[][] = [];
  let actual: T[] = [];
  for (const x of xs) {
    if (ok(x)) actual.push(x);
    else if (actual.length) {
      out.push(actual);
      actual = [];
    }
  }
  if (actual.length) out.push(actual);
  return out;
}

export function BandChart({ points, ariaLabel, height = 200, formatValue }: Props) {
  const valores = points.flatMap((p) => [p.p10, p.p50, p.p90]).filter((v): v is number => v !== null);
  const lo = valores.length ? Math.min(...valores) : 0;
  const hi = valores.length ? Math.max(...valores) : 1;
  const span = hi - lo || 1;
  const n = Math.max(points.length, 1);
  const x = (i: number) => PAD.l + ((W - PAD.l - PAD.r) * (i + 0.5)) / n;
  const y = (v: number) => PAD.t + (height - PAD.t - PAD.b) * (1 - (v - lo) / span);
  const idx = points.map((p, i) => ({ ...p, i }));
  const paso = Math.ceil(n / 12);

  return (
    <svg viewBox={`0 0 ${W} ${height}`} role="img" aria-label={ariaLabel} className="h-auto w-full">
      {[lo, (lo + hi) / 2, hi].map((v) => (
        <g key={v}>
          <line x1={PAD.l} x2={W - PAD.r} y1={y(v)} y2={y(v)} stroke="var(--grid)" strokeWidth={1} />
          <text x={PAD.l - 6} y={y(v) + 4} textAnchor="end" className="num fill-fg-3 text-[11px]">
            {formatValue(v)}
          </text>
        </g>
      ))}
      {tramos(idx, (p) => p.p10 !== null && p.p90 !== null).map((t) => (
        <polygon
          key={`b${t[0].i}`}
          fill="var(--series-1)"
          fillOpacity={0.18}
          points={[
            ...t.map((p) => `${x(p.i)},${y(p.p90!)}`),
            ...[...t].reverse().map((p) => `${x(p.i)},${y(p.p10!)}`),
          ].join(" ")}
        />
      ))}
      {tramos(idx, (p) => p.p50 !== null).map((t) =>
        t.length === 1 ? (
          <circle key={`m${t[0].i}`} cx={x(t[0].i)} cy={y(t[0].p50!)} r={2.5} fill="var(--series-1)" />
        ) : (
          <polyline
            key={`m${t[0].i}`}
            fill="none"
            stroke="var(--series-1)"
            strokeWidth={2}
            points={t.map((p) => `${x(p.i)},${y(p.p50!)}`).join(" ")}
          />
        ),
      )}
      {idx
        .filter((p) => p.i % paso === 0)
        .map((p) => (
          <text key={p.i} x={x(p.i)} y={height - 6} textAnchor="middle" className="num fill-fg-3 text-[11px]">
            {p.label}
          </text>
        ))}
    </svg>
  );
}
