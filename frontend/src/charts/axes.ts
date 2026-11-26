// Formateadores del eje de tiempo de uPlot (IUI-F1-03): es-PE en 24 h («14:00», «25/11»), compartidos por todos los gráficos.
const hora = new Intl.DateTimeFormat("es-PE", { hour: "2-digit", minute: "2-digit", hourCycle: "h23" });
const dia = new Intl.DateTimeFormat("es-PE", { day: "2-digit", month: "2-digit" });

/** Marcas del eje X: hora si el paso es menor a un día, día y mes si no. `incr` en segundos. */
export function timeAxisValues(_u: unknown, splits: number[], _axis: number, _space: number, incr: number): string[] {
  const f = incr >= 86_400 ? dia : hora;
  return splits.map((s) => f.format(new Date(s * 1000)));
}

/** Al menos 3 marcas «redondas» en Y, también con poco alto o un rango plano. */
export function ySplits(min: number, max: number): number[] {
  if (!(max > min)) return [min - 1, min, min + 1];
  const bruto = (max - min) / 4;
  const mag = 10 ** Math.floor(Math.log10(bruto));
  const paso = ([1, 2, 2.5, 5, 10].find((m) => m * mag >= bruto) ?? 10) * mag;
  const marcas: number[] = [];
  for (let v = Math.ceil(min / paso) * paso; v <= max + paso * 1e-9; v += paso) marcas.push(+v.toFixed(10));
  return marcas.length >= 3 ? marcas : [min, (min + max) / 2, max];
}
