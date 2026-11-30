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
  // Con menos de 4 lecturas un trazo suelto confunde: se dice con palabras (H8 de la crítica de F6).
  if (nums.length > 0 && nums.length < 4)
    return (
      <span aria-hidden="true" className="block w-[88px] text-xs leading-[22px] whitespace-nowrap text-fg-3">
        {t("chart.fewReadings")}
      </span>
    );
  if (nums.length < 2) return <span aria-hidden="true" className="block h-[22px] w-[88px]" />;
  const lo = Math.min(...nums);
  const span = Math.max(...nums) - lo || 1;
  const x = (i: number) => (width * i) / Math.max(values.length - 1, 1);
  const y = (v: number) => 2 + (height - 4) * (1 - (v - lo) / span);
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
  return (
    <svg aria-hidden="true" width={width} height={height} viewBox={`0 0 ${width} ${height}`} className="block">
      <path d={d} fill="none" stroke="var(--series-1)" strokeWidth={1.5} strokeLinejoin="round" />
    </svg>
  );
}
