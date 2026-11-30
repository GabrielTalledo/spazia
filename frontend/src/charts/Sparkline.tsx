// Mini serie diaria de un indicador en la tabla del catálogo (FE-46): decorativa, la cifra y la tabla de detalle dan el dato.
// Los días sin valor cortan la línea (INV-03).
import { t } from "../i18n";

interface Props {
  values: (number | null)[];
  width?: number;
  height?: number;
}

export function Sparkline({ values, width = 88, height = 22 }: Props) {
  const nums = values.filter((v): v is number => v !== null);
  if (nums.length === 0) return <span aria-hidden="true" className="block h-[22px] w-[88px]" />;
  // Con menos de 4 lecturas se dibuja lo que hay, con puntos, y se aclara con palabras (H8 de la crítica de F6, CAMBIO-017).
  const pocas = nums.length < 4;
  if (pocas) height = 14;
  const lo = Math.min(...nums);
  const span = Math.max(...nums) - lo || 1;
  const x = (i: number) => (values.length > 1 ? (width * i) / (values.length - 1) : width / 2);
  const y = (v: number) => (nums.every((n) => n === lo) ? height / 2 : 2 + (height - 4) * (1 - (v - lo) / span));
  let d = "";
  let corte = true;
  values.forEach((v, i) => {
    if (v === null) {
      corte = true;
      return;
    }
    d += `${corte ? "M" : "L"}${x(i).toFixed(1)},${y(v).toFixed(1)}`;
    corte = false;
  });
  const svg = (
    <svg aria-hidden="true" width={width} height={height} viewBox={`0 0 ${width} ${height}`} className="block">
      <path d={d} fill="none" stroke="var(--series-1)" strokeWidth={1.5} strokeLinejoin="round" />
      {pocas
        ? values.map((v, i) =>
            v === null ? null : <circle key={i} cx={x(i)} cy={y(v)} r={2} fill="var(--series-1)" />,
          )
        : null}
    </svg>
  );
  if (!pocas) return svg;
  return (
    <span aria-hidden="true" className="block w-[88px]">
      {svg}
      <span className="block text-[11px] leading-none whitespace-nowrap text-fg-3">{t("chart.fewReadings")}</span>
    </span>
  );
}
