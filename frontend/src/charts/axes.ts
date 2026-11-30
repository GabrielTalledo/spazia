// Formateadores del eje de tiempo de uPlot (IUI-F1-03), compartidos por todos los gráficos: siguen la hora y la fecha
// que la persona eligió (FE-95).
import { formatAxisDate, formatClock } from "../lib/datetime";
export function timeAxisValues(_u: unknown, splits: number[], _axis: number, _space: number, incr: number): string[] {
  const f = incr >= 86_400 ? formatAxisDate : formatClock;
  return splits.map((s) => f(s * 1000));
}

/** Al menos 3 marcas «redondas» en Y, también con poco alto o un rango plano. */
export function ySplits(min: number, max: number): number[] {
  if (!(max > min)) return [min - 1, min, min + 1];
  const bruto = (max - min) / 4;
  const mag = 10 ** Math.floor(Math.log10(bruto));
  let paso = ([1, 2, 2.5, 5, 10].find((m) => m * mag >= bruto) ?? 10) * mag;
  // Con un rango estrecho caben menos de 3 marcas: se achica el paso en vez de rotular valores sin redondear.
  for (let intento = 0; intento < 6; intento++) {
    const marcas: number[] = [];
    for (let v = Math.ceil(min / paso) * paso; v <= max + paso * 1e-9; v += paso) marcas.push(+v.toFixed(10));
    if (marcas.length >= 3) return marcas;
    paso /= 2;
  }
  return [min, (min + max) / 2, max].map((v) => +v.toPrecision(3));
}
