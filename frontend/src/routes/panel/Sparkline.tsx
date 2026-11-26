// Mini gráfico de 64 px de una celda: línea SVG que se corta en los huecos y nunca baja a cero (INV-03); solo decorativo.
import type { SeriesPoint } from "../../api/endpoints";

interface Props {
  points: SeriesPoint[];
  width?: number;
  height?: number;
}

export function Sparkline({ points, width = 64, height = 24 }: Props) {
  const valores = points.map((p) => p.mean);
  const reales = valores.filter((v): v is number => v !== null);
  if (reales.length < 2) {
    return <div aria-hidden="true" className="w-(--spark-w) border-t border-dashed border-nodata" />;
  }
  const min = Math.min(...reales);
  const rango = Math.max(...reales) - min || 1;
  const dx = width / (valores.length - 1);
  let d = "";
  let enTrazo = false;
  valores.forEach((v, i) => {
    if (v === null) {
      enTrazo = false;
      return;
    }
    const y = height - 2 - ((v - min) / rango) * (height - 4);
    d += `${enTrazo ? "L" : "M"}${(i * dx).toFixed(1)} ${y.toFixed(1)}`;
    enTrazo = true;
  });
  return (
    <svg aria-hidden="true" width={width} height={height} viewBox={`0 0 ${width} ${height}`} className="shrink-0">
      <path d={d} fill="none" stroke="var(--series-1)" strokeWidth="1.5" strokeLinejoin="round" />
    </svg>
  );
}
