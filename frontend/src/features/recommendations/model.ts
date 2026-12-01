// Lógica pura de las recomendaciones: textos por nivel, nombre y fuente de cada regla, orden y nivel del índice de condición.
import type { Key as MessageKey } from "../../i18n";
import type { BadgeTone } from "../../components/ui/Badge";
import type { ConditionIndex, Recommendation, RecommendationLevel, SeverityLevel } from "./api";

export const LEVEL = {
  info: { key: "recs.level.info", tone: "accent", rank: 0 },
  caution: { key: "recs.level.caution", tone: "warn", rank: 1 },
  warning: { key: "recs.level.warning", tone: "critical", rank: 2 },
} as const satisfies Record<RecommendationLevel, { key: MessageKey; tone: BadgeTone; rank: number }>;

export const INDEX_LEVEL = {
  low: { key: "recs.index.level.low", tone: "ok" },
  moderate: { key: "recs.index.level.moderate", tone: "warn" },
  high: { key: "recs.index.level.high", tone: "warn" },
  very_high: { key: "recs.index.level.veryHigh", tone: "critical" },
  extreme: { key: "recs.index.level.extreme", tone: "critical" },
} as const satisfies Record<SeverityLevel, { key: MessageKey; tone: BadgeTone }>;

const RULES = {
  sunscreen: { key: "recs.rule.sunscreen", source: "recs.source.uv" },
  sunglasses: { key: "recs.rule.sunglasses", source: "recs.source.uv" },
  long_sleeves: { key: "recs.rule.longSleeves", source: "recs.source.uv" },
  shade_break: { key: "recs.rule.shadeBreak", source: "recs.source.heat" },
  hydration: { key: "recs.rule.hydration", source: "recs.source.heat" },
  no_recent_data: { key: "recs.rule.noRecentData", source: "recs.source.data" },
  rain_expected: { key: "recs.rule.rain", source: "recs.source.forecast" },
} as const satisfies Record<string, { key: MessageKey; source: MessageKey }>;

const OTHER = { key: "recs.rule.other", source: null } as const;

/** Nombre legible y fuente de la regla que produjo el consejo; un código desconocido nunca se muestra. */
export function ruleOf(code: string): { key: MessageKey; source: MessageKey | null } {
  return Object.hasOwn(RULES, code) ? RULES[code as keyof typeof RULES] : OTHER;
}

/** Más importantes primero; a igual nivel se conserva el orden del servidor. */
export function sortRecommendations(lista: readonly Recommendation[]): Recommendation[] {
  return lista
    .map((r, i) => ({ r, i }))
    .sort((a, b) => LEVEL[b.r.level].rank - LEVEL[a.r.level].rank || a.i - b.i)
    .map(({ r }) => r);
}

/** Descarta los consejos ya vencidos según su validez. */
export function stillValid(lista: readonly Recommendation[], ahora: number): Recommendation[] {
  return lista.filter((r) => !r.valid_until || Date.parse(r.valid_until) > ahora);
}

export interface IndexView {
  level: { key: MessageKey; tone: (typeof INDEX_LEVEL)[SeverityLevel]["tone"] } | null;
  by: MessageKey | null;
  uv: MessageKey | null;
  heat: MessageKey | null;
  step: boolean;
}

/** Traduce el índice de condición a textos del catálogo; sin índice o sin nivel devuelve un nivel vacío. */
export function indexView(ci: ConditionIndex | null | undefined): IndexView {
  const nivel = (l: SeverityLevel | null | undefined) => (l ? INDEX_LEVEL[l].key : null);
  return {
    level: ci?.level ? INDEX_LEVEL[ci.level] : null,
    by: ci?.determined_by === "uv" ? "recs.index.byUv" : ci?.determined_by === "heat" ? "recs.index.byHeat" : null,
    uv: nivel(ci?.uv_level),
    heat: nivel(ci?.heat_level),
    step: Boolean(ci?.level && ci.occupancy_step),
  };
}

/** Un minuto: con datos más viejos, un cambio del estado actual pide releer los consejos. */
export const REFRESH_AFTER_MS = 60_000;
export const shouldRefresh = (actualizado: number, ahora: number) => ahora - actualizado >= REFRESH_AFTER_MS;
