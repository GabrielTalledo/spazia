// Ventanas de series alineadas a la rejilla de 5 min (X-19, D-08): la misma clave de caché durante 5 min.
export const GRID_MS = 5 * 60_000;

export const alignDown = (ms: number) => Math.floor(ms / GRID_MS) * GRID_MS;

/** Ventana [from, to) que termina en la rejilla anterior a `ahora`; `from` también cae en la rejilla. */
export function alignedWindow(ahora: number, duracionMs: number): { from: string; to: string } {
  const hasta = alignDown(ahora);
  const desde = alignDown(hasta - duracionMs);
  return { from: new Date(desde).toISOString(), to: new Date(hasta).toISOString() };
}
