// Banda P10–P90 con la mediana sobre categorías ordenadas (hora, día o semana; FE-76) en SVG ligero: los huecos sin dato
// cortan la línea en lugar de unirse (INV-03). La tabla «Ver datos» la pone quien lo usa. Base: PerfilHorario del MVP.
// Todo lo demás es opcional: umbral, zonas de categoría, tramo resaltado, segunda serie y cursor de grupo (CAMBIO-022).
import { CursorArea, type CursorProps } from "./CursorArea";

interface Point {
  label: string;
  p10: number | null;
  p50: number | null;
  p90: number | null;
}

interface Props extends CursorProps {
  /** Línea de umbral. */
  threshold?: number;
  /** Fondos por categoría, con valores de la variable. */
  zones?: { from?: number; to?: number; color: string }[];
  /** Tramo de la mediana que se resalta, por índices. */
  highlight?: { from: number; to: number };
  /** Segunda serie punteada, en su propia escala salvo que comparta la de la principal. */
  overlay?: (number | null)[];
  overlayShared?: boolean;
  /** Ancho del lienzo; menor para que el texto siga legible en gráficos pequeños. */
  width?: number;
  /** Texto sobre el área de dibujo, arriba a la derecha. */
  corner?: string;
  points: Point[];
  ariaLabel: string;
  height?: number;
  formatValue: (v: number) => string;
}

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

export function BandChart({
  points,
  ariaLabel,
  height = 200,
  formatValue,
  threshold,
  zones,
  highlight,
  overlay,
  overlayShared,
  corner,
  width: W = 640,
  ...cursor
}: Props) {
  const shared = overlayShared ? (overlay ?? []) : [];
  const valores = [...points.flatMap((p) => [p.p10, p.p50, p.p90]), ...shared].filter((v): v is number => v !== null);
  const extra = threshold === undefined || !valores.length ? valores : [...valores, threshold];
  const lo = extra.length ? Math.min(...extra) : 0;
  const hi = extra.length ? Math.max(...extra) : 1;
  const over = (overlay ?? []).filter((v): v is number => v !== null);
  const overLo = over.length ? Math.min(...over) : 0;
  const overSpan = (over.length ? Math.max(...over) : 1) - overLo || 1;
  // Con texto en la esquina, el dibujo baja para que ningún trazo lo cruce.
  const top = corner ? 22 : PAD.t;
  const yOver = (v: number) => top + (height - top - PAD.b) * (1 - (v - overLo) / overSpan);
  const span = hi - lo || 1;
  const n = Math.max(points.length, 1);
  const x = (i: number) => PAD.l + ((W - PAD.l - PAD.r) * (i + 0.5)) / n;
  const y = (v: number) => top + (height - top - PAD.b) * (1 - (v - lo) / span);
  const idx = points.map((p, i) => ({ ...p, i }));
  const paso = Math.ceil(n / (W < 640 ? 8 : 12));

  const marked = typeof cursor.active === "number" && cursor.active < points.length ? idx[cursor.active] : undefined;
  const clamp = (v: number) => Math.min(hi, Math.max(lo, v));

  return (
    <CursorArea n={n} width={W} left={PAD.l} right={PAD.r} label={ariaLabel} {...cursor}>
      <svg viewBox={`0 0 ${W} ${height}`} role="img" aria-label={ariaLabel} className="h-auto w-full">
        {valores.length > 0 &&
          zones?.map((z) => {
            const above = y(clamp(z.to ?? hi));
            const below = y(clamp(z.from ?? lo));
            return below > above ? (
              <rect
                key={z.color}
                x={PAD.l}
                width={W - PAD.l - PAD.r}
                y={above}
                height={below - above}
                fill={z.color}
                fillOpacity={0.14}
              />
            ) : null;
          })}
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
        {threshold !== undefined && valores.length > 0 && (
          <line
            x1={PAD.l}
            x2={W - PAD.r}
            y1={y(threshold)}
            y2={y(threshold)}
            stroke="var(--fg-2)"
            strokeDasharray="6 4"
          />
        )}
        {highlight &&
          typeof points[highlight.from]?.p50 === "number" &&
          typeof points[highlight.to]?.p50 === "number" && (
            <line
              x1={x(highlight.from)}
              y1={y(points[highlight.from]!.p50!)}
              x2={x(highlight.to)}
              y2={y(points[highlight.to]!.p50!)}
              stroke="var(--accent)"
              strokeWidth={5}
              strokeLinecap="round"
            />
          )}
        {overlay &&
          tramos(
            overlay.map((v, i) => ({ v, i })),
            (p) => p.v !== null,
          ).map((t) => (
            <polyline
              key={`o${t[0].i}`}
              fill="none"
              stroke="var(--series-2)"
              strokeWidth={2}
              strokeDasharray="3 3"
              strokeLinecap="round"
              points={(t.length === 1 ? [t[0]!, t[0]!] : t)
                .map((p) => `${x(p.i)},${(overlayShared ? y : yOver)(p.v!)}`)
                .join(" ")}
            />
          ))}
        {corner && (
          <text x={W - PAD.r - 4} y={12} textAnchor="end" className="num fill-fg-2 text-[12px]">
            {corner}
          </text>
        )}
        {marked && (
          <g>
            <line x1={x(marked.i)} x2={x(marked.i)} y1={top} y2={height - PAD.b} stroke="var(--fg-3)" />
            {marked.p50 !== null && <circle cx={x(marked.i)} cy={y(marked.p50)} r={4} fill="var(--series-1)" />}
          </g>
        )}
        {idx
          .filter((p) => p.i % paso === 0)
          .map((p) => (
            <text key={p.i} x={x(p.i)} y={height - 6} textAnchor="middle" className="num fill-fg-3 text-[11px]">
              {p.label}
            </text>
          ))}
      </svg>
    </CursorArea>
  );
}
