// Respaldo de la base ráster del mapa (ADR-0012, D-15): si las teselas no cargan se baja un escalón hasta el plano,
// que dibuja solo el polígono y el nodo. Adaptado del MVP. El origen sale de la configuración del despliegue (VITE_MAP_TILES);
// sin él, el mapa usa el plano y no pide nada fuera del sitio (la CSP aún no admite orígenes de teselas).
export type TileSource = "raster" | "plain";

/** Errores de tesela sin ninguna cargada a partir de los cuales se cambia de base. */
export const TILE_ERROR_LIMIT = 4;

export function shouldFallback(counts: { errors: number; loaded: number }): boolean {
  return counts.loaded === 0 && counts.errors >= TILE_ERROR_LIMIT;
}

/** Plantilla `{z}/{x}/{y}` configurada, o null si no hay base ráster. */
export function tileTemplate(): string | null {
  const plantilla = (import.meta.env.VITE_MAP_TILES as string | undefined)?.trim();
  return plantilla && /\{z\}.*\{x\}.*\{y\}/.test(plantilla) ? plantilla : null;
}

export function tileUrl(plantilla: string, z: number, x: number, y: number): string {
  const n = 2 ** z;
  const xm = ((x % n) + n) % n;
  return plantilla.replace("{z}", String(z)).replace("{x}", String(xm)).replace("{y}", String(y));
}
