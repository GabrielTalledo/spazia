// Horario del espacio (FE-80, FE-106): días con tramos «HH:MM–HH:MM» ordenados y sin solaparse, como los valida el núcleo.
import { formatWallTime } from "../../lib/datetime";
export const DAYS = ["mon", "tue", "wed", "thu", "fri", "sat", "sun"] as const;
export type Day = (typeof DAYS)[number];
export type Interval = [string, string];
export type OpeningHours = Partial<Record<Day, Interval[]>>;

export const DEFAULT_HOURS: OpeningHours = Object.fromEntries(DAYS.map((d) => [d, [["06:00", "22:00"]]]));

const HORA = /^([01]\d|2[0-3]):[0-5]\d$/;
const minutos = (h: string) => Number(h.slice(0, 2)) * 60 + Number(h.slice(3));

/** Lee el horario del contrato; ignora lo que no tenga forma de tramo. */
export function readHours(raw: unknown): OpeningHours {
  const fuente = (raw ?? {}) as Record<string, unknown>;
  const out: OpeningHours = {};
  for (const d of DAYS) {
    const lista = fuente[d];
    if (!Array.isArray(lista)) continue;
    out[d] = lista.filter(
      (t): t is Interval => Array.isArray(t) && typeof t[0] === "string" && typeof t[1] === "string",
    );
  }
  return out;
}

export const formatIntervals = (tramos: readonly Interval[] | undefined) =>
  (tramos ?? []).map(([a, b]) => `${a}–${b}`).join(", ");

/** Tramos para leer, con la hora que la persona eligió; `formatIntervals` queda para los campos de edición. */
export const showIntervals = (tramos: readonly Interval[] | undefined) =>
  (tramos ?? []).map(([a, b]) => `${formatWallTime(a)}–${formatWallTime(b)}`).join(", ");

/** Un solo tramo de 00:00 a 00:00 (o a 24:00 o 23:59) es «abierto todo el día», no un tramo vacío (H7 de la crítica de F6). */
export const isAllDay = (tramos: readonly Interval[] | undefined) =>
  tramos?.length === 1 &&
  tramos[0][0].slice(0, 5) === "00:00" &&
  ["00:00", "24:00", "23:59"].includes(tramos[0][1].slice(0, 5));

/** Sin tramos en ningún día: el espacio no tiene horario cargado (se muestra «Sin horario», no siete «Cerrado»). */
export const hasNoHours = (h: OpeningHours) => DAYS.every((d) => !h[d]?.length);

export type HoursProblem = "format" | "order" | "overlap";

/** Convierte «06:00–12:00, 14:00–22:00» (guion o raya) en tramos; vacío significa cerrado. */
export function parseIntervals(texto: string): { tramos: Interval[]; problem: HoursProblem | null } {
  const partes = texto
    .split(/[,;]/)
    .map((p) => p.trim())
    .filter(Boolean);
  const tramos: Interval[] = [];
  for (const p of partes) {
    const m = p.split(/\s*[-–]\s*/);
    if (m.length !== 2 || !HORA.test(m[0]) || !HORA.test(m[1])) return { tramos: [], problem: "format" };
    if (minutos(m[1]) <= minutos(m[0])) return { tramos: [], problem: "order" };
    tramos.push([m[0], m[1]]);
  }
  tramos.sort((a, b) => minutos(a[0]) - minutos(b[0]));
  for (let i = 1; i < tramos.length; i++) {
    if (minutos(tramos[i][0]) < minutos(tramos[i - 1][1])) return { tramos: [], problem: "overlap" };
  }
  return { tramos, problem: null };
}

/** Día de la semana en la zona horaria del espacio (no en la del navegador). */
export function todayIn(timezone: string | undefined, now = Date.now()): Day {
  let corto = "Mon";
  try {
    corto = new Intl.DateTimeFormat("en-US", { weekday: "short", timeZone: timezone || undefined }).format(now);
  } catch {
    corto = new Intl.DateTimeFormat("en-US", { weekday: "short" }).format(now);
  }
  return corto.slice(0, 3).toLowerCase() as Day;
}
