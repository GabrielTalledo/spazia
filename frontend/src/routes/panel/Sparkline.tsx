// Mini gráfico de 64 px de una celda: línea SVG que se corta en los huecos y nunca baja a cero (INV-03); solo decorativo.
import type { SeriesPoint } from "../../api/endpoints";
import { t } from "../../i18n";

/** Con menos lecturas se dibuja lo que hay (trazo y puntos) y se aclara «Pocas lecturas» (H8 de la crítica de F6, CAMBIO-017). */
export const MIN_SPARK_POINTS = 4;

interface Props {
  points: Pick<SeriesPoint, "mean">[];
  width?: number;
  height?: number;
  /** Ocupa el alto y el ancho de su contenedor (con posición relativa) sin engrosar el trazo. */
  fluid?: boolean;
}

export function Sparkline({ points, fluid = false, width = fluid ? 300 : 64, height = fluid ? 100 : 24 }: Props) {
  const valores = points.map((p) => p.mean);
  const reales = valores.filter((v): v is number => v !== null);
  if (reales.length === 0) {
    const ancho = fluid ? "absolute inset-x-0 bottom-1" : "w-(--spark-w)";
    return <div aria-hidden="true" className={`${ancho} border-t border-dashed border-nodata`} />;
  }
  const pocas = reales.length < MIN_SPARK_POINTS;
  // Sin la versión fluida, el rótulo ocupa la franja inferior y el trazo se acomoda arriba.
  const alto = pocas && !fluid ? height - 10 : height;
  const min = Math.min(...reales);
  const rango = Math.max(...reales) - min || 1;
  const dx = valores.length > 1 ? width / (valores.length - 1) : 0;
  const puntos: [number, number][] = [];
  let d = "";
  let area = "";
  let tramo = "";
  let desde = 0;
  let hasta = 0;
  // El área bajo el trazo (solo en la versión fluida) se cierra contra la base en cada tramo con datos.
  const cerrar = () => {
    if (tramo) area += `M${desde.toFixed(1)} ${alto}${tramo}L${hasta.toFixed(1)} ${alto}Z`;
    tramo = "";
  };
  valores.forEach((v, i) => {
    if (v === null) {
      cerrar();
      return;
    }
    // Un solo valor se dibuja al centro; varios iguales, en una recta a media altura.
    const x = valores.length > 1 ? i * dx : width / 2;
    const y = rango === 1 && reales.every((r) => r === min) ? alto / 2 : alto - 2 - ((v - min) / rango) * (alto - 4);
    puntos.push([x, y]);
    d += `${tramo ? "L" : "M"}${x.toFixed(1)} ${y.toFixed(1)}`;
    if (!tramo) desde = x;
    tramo += `L${x.toFixed(1)} ${y.toFixed(1)}`;
    hasta = x;
  });
  cerrar();
  const svg = (
    <svg
      aria-hidden="true"
      width={fluid ? "100%" : width}
      height={fluid ? "100%" : alto}
      viewBox={`0 0 ${width} ${alto}`}
      preserveAspectRatio={fluid ? "none" : undefined}
      className={fluid ? "absolute inset-0" : "shrink-0"}
    >
      {fluid && !pocas ? <path d={area} fill="var(--series-1)" fillOpacity={0.08} stroke="none" /> : null}
      <path
        d={d}
        fill="none"
        stroke="var(--series-1)"
        strokeWidth="1.5"
        strokeLinejoin="round"
        vectorEffect="non-scaling-stroke"
      />
      {pocas && !fluid
        ? puntos.map(([x, y]) => <circle key={`${x}-${y}`} cx={x} cy={y} r={2} fill="var(--series-1)" />)
        : null}
    </svg>
  );
  if (!pocas) return svg;
  const rotulo = <span className="text-[11px] leading-none text-fg-3">{t("chart.fewReadings")}</span>;
  return fluid ? (
    <>
      {svg}
      {/* En la versión fluida el viewBox se estira: los puntos se marcan en HTML para que no se deformen. */}
      {puntos.map(([x, y]) => (
        <span
          key={`${x}-${y}`}
          aria-hidden="true"
          className="absolute size-1.5 -translate-x-1/2 -translate-y-1/2 rounded-full bg-(--series-1)"
          style={{ left: `${(x / width) * 100}%`, top: `${(y / alto) * 100}%` }}
        />
      ))}
      <span aria-hidden="true" className="absolute right-1 bottom-1">
        {rotulo}
      </span>
    </>
  ) : (
    <span aria-hidden="true" className="flex w-(--spark-w) shrink-0 flex-col items-end gap-0.5">
      {svg}
      {rotulo}
    </span>
  );
}
