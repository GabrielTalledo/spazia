// Capas del mapa (FE-50, SD-02): tramo por valor, valor vigente por capa y color de cada nivel desde los tokens.
// El servidor manda los rangos (OMS, NWS o propios); el color nunca viene del servidor.
import type { components } from "../../api/schema";

type Schemas = components["schemas"];
export type MapLayer = Schemas["MapLayer"];
export type MapBand = Schemas["MapBand"];
export type LayerId = MapLayer["layer"];
export type Level = Schemas["SeverityLevel"];
type Conditions = Schemas["CurrentConditions"];

export const LAYERS: LayerId[] = ["occupancy", "temperature", "humidity", "uv"];
export const LEVELS: Level[] = ["low", "moderate", "high", "very_high", "extreme"];

/** Código de la variable del catálogo que alimenta cada capa. */
export const LAYER_VARIABLE: Record<Exclude<LayerId, "occupancy">, string> = {
  temperature: "temp_c",
  humidity: "rh",
  uv: "uv_index",
};

/** Tramo [from, to) que contiene el valor; null sin valor o sin tramo. */
export function bandFor(value: number | null | undefined, bands: readonly MapBand[]): MapBand | null {
  if (value === null || value === undefined || !Number.isFinite(value)) return null;
  return bands.find((b) => (b.from === undefined || value >= b.from) && (b.to === undefined || value < b.to)) ?? null;
}

export interface LayerReading {
  value: number | null;
  stale: boolean;
  ts: string | null;
}

/** Valor de la capa en la unidad de sus tramos; la ocupación va en fracción de la capacidad. */
export function layerReading(layer: LayerId, c: Conditions | undefined, capacity: number | undefined): LayerReading {
  if (!c) return { value: null, stale: false, ts: null };
  if (layer === "occupancy") {
    const n = c.occupancy.count;
    return { value: n === null || !capacity ? null : n / capacity, stale: false, ts: c.occupancy.ts };
  }
  const v = c.variables.find((x) => x.code === LAYER_VARIABLE[layer]);
  return { value: v?.stale ? null : (v?.value ?? null), stale: Boolean(v?.stale), ts: v?.ts ?? null };
}

/** Color de relleno por capa y nivel: escalas de categoría (IUV, calor) o semánticas; el texto va aparte, nunca solo el color. */
export function levelFill(layer: LayerId, level: Level): string {
  if (layer === "uv") return `var(--cat-iuv-${level.replace("_", "-")})`;
  if (layer === "temperature") {
    const calor: Record<Level, string> = {
      low: "var(--ok)",
      moderate: "var(--cat-heat-caution)",
      high: "var(--cat-heat-extreme-caution)",
      very_high: "var(--cat-heat-danger)",
      extreme: "var(--cat-heat-extreme-danger)",
    };
    return calor[level];
  }
  return level === "low" ? "var(--ok)" : level === "moderate" ? "var(--warn)" : "var(--critical)";
}

export type BandProblem = "empty" | "edges" | "order" | "gap";

/** Mismas reglas que el servidor (422): crecientes, contiguos, el primero sin from y el último sin to. */
export function bandsProblem(bands: readonly MapBand[]): BandProblem | null {
  if (bands.length === 0) return "empty";
  if (bands[0].from !== undefined || bands.at(-1)?.to !== undefined) return "edges";
  for (let i = 0; i < bands.length - 1; i++) {
    const [a, b] = [bands[i], bands[i + 1]];
    if (a.to === undefined || b.from === undefined) return "gap";
    if (a.to !== b.from) return "gap";
    if (a.from !== undefined && a.to <= a.from) return "order";
  }
  return null;
}

/** Límites internos editables (n − 1 cortes) y su reconstrucción en tramos. */
export const cutsOf = (bands: readonly MapBand[]) => bands.slice(0, -1).map((b) => b.to ?? 0);

export function bandsFromCuts(levels: readonly Level[], cuts: readonly number[]): MapBand[] {
  return levels.map((level, i) => ({
    ...(i > 0 ? { from: cuts[i - 1] } : {}),
    ...(i < levels.length - 1 ? { to: cuts[i] } : {}),
    level,
  }));
}
