// Formateadores del eje de tiempo de uPlot (IUI-F1-03): es-PE en 24 h («14:00», «25/11»), compartidos por todos los gráficos.
const hora = new Intl.DateTimeFormat("es-PE", { hour: "2-digit", minute: "2-digit", hourCycle: "h23" });
const dia = new Intl.DateTimeFormat("es-PE", { day: "2-digit", month: "2-digit" });

/** Marcas del eje X: hora si el paso es menor a un día, día y mes si no. `incr` en segundos. */
export function timeAxisValues(_u: unknown, splits: number[], _axis: number, _space: number, incr: number): string[] {
  const f = incr >= 86_400 ? dia : hora;
  return splits.map((s) => f.format(new Date(s * 1000)));
}
