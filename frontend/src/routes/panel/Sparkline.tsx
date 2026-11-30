// Mini gráfico de 64 px de una celda: línea SVG que se corta en los huecos y nunca baja a cero (INV-03); solo decorativo.
import type { SeriesPoint } from "../../api/endpoints";
import { t } from "../../i18n";

/** Con menos lecturas un trazo parece un error de dibujo: se dice «Pocas lecturas» (H8 de la crítica de F6). */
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
  if (reales.length > 0 && reales.length < MIN_SPARK_POINTS) {
    return (
      <span
        aria-hidden="true"
        className={
          fluid
            ? "absolute inset-x-0 bottom-1 text-xs text-fg-3"
            : "w-(--spark-w) shrink-0 text-right text-xs text-fg-3"
        }
      >
        {t("chart.fewReadings")}
      </span>
    );
  }
  if (reales.length < 2) {
    const ancho = fluid ? "absolute inset-x-0 bottom-1" : "w-(--spark-w)";
    return <div aria-hidden="true" className={`${ancho} border-t border-dashed border-nodata`} />;
  }
  const min = Math.min(...reales);
  const rango = Math.max(...reales) - min || 1;
  const dx = width / (valores.length - 1);
  let d = "";
  let area = "";
  let tramo = "";
  let desde = 0;
  let hasta = 0;
  // El área bajo el trazo (solo en la versión fluida) se cierra contra la base en cada tramo con datos.
  const cerrar = () => {
    if (tramo) area += `M${desde.toFixed(1)} ${height}${tramo}L${hasta.toFixed(1)} ${height}Z`;
    tramo = "";
  };
  valores.forEach((v, i) => {
    if (v === null) {
      cerrar();
      return;
    }
    const x = i * dx;
    const y = height - 2 - ((v - min) / rango) * (height - 4);
    d += `${tramo ? "L" : "M"}${x.toFixed(1)} ${y.toFixed(1)}`;
    if (!tramo) desde = x;
    tramo += `L${x.toFixed(1)} ${y.toFixed(1)}`;
    hasta = x;
  });
  cerrar();
  return (
    <svg
      aria-hidden="true"
      width={fluid ? "100%" : width}
      height={fluid ? "100%" : height}
      viewBox={`0 0 ${width} ${height}`}
      preserveAspectRatio={fluid ? "none" : undefined}
      className={fluid ? "absolute inset-0" : "shrink-0"}
    >
      {fluid ? <path d={area} fill="var(--series-1)" fillOpacity={0.08} stroke="none" /> : null}
      <path
        d={d}
        fill="none"
        stroke="var(--series-1)"
        strokeWidth="1.5"
        strokeLinejoin="round"
        vectorEffect="non-scaling-stroke"
      />
    </svg>
  );
}
