// Cifras de la bandeja calculadas con las incidencias ya cargadas: conteos, llegadas por día y lo pendiente (FE-20).
import { todayLima } from "../board/model";
import type { Incident } from "./api";

const DAY_MS = 86_400_000;

export function countBy<T extends string>(items: readonly Incident[], keys: readonly T[], of: (i: Incident) => T) {
  return keys.map((key) => ({ key, count: items.filter((i) => of(i) === key).length }));
}

/** Reportes por día de Lima en los últimos `days` días, del más antiguo a hoy. */
export function dailyCounts(items: readonly Incident[], now: number, days: number) {
  const created = items.map((i) => todayLima(Date.parse(i.created_at)));
  return Array.from({ length: days }, (_, i) => {
    const day = todayLima(now - (days - 1 - i) * DAY_MS);
    return { day, count: created.filter((c) => c === day).length };
  });
}

/** Tope del eje: múltiplo de 4 y al menos 4, para que la marca media sea entera y un solo reporte no llene el alto. */
export const scaleMax = (counts: readonly number[]) => Math.max(1, Math.ceil(Math.max(0, ...counts) / 4)) * 4;

export const WEEKDAYS = ["mon", "tue", "wed", "thu", "fri", "sat", "sun"] as const;
export const DAY_PARTS = ["night", "morning", "afternoon", "evening"] as const;
/** Lima no cambia de hora: siempre cinco horas detrás de UTC. */
const LIMA_OFFSET_MS = 5 * 3_600_000;
const limaClock = (iso: string) => new Date(Date.parse(iso) - LIMA_OFFSET_MS);

export const byWeekday = (items: readonly Incident[]) =>
  countBy(items, WEEKDAYS, (i) => WEEKDAYS[(limaClock(i.created_at).getUTCDay() + 6) % 7]!);

/** Tramos de seis horas desde la medianoche de Lima. */
export const byDayPart = (items: readonly Incident[]) =>
  countBy(items, DAY_PARTS, (i) => DAY_PARTS[Math.floor(limaClock(i.created_at).getUTCHours() / 6)]!);

/** Días de calendario de Lima transcurridos desde un instante. */
export const ageInDays = (iso: string, now: number) =>
  Math.max(0, Math.round((Date.parse(todayLima(now)) - Date.parse(todayLima(Date.parse(iso)))) / DAY_MS));

/** Lo ya resuelto o descartado, con el último cambio primero. */
export const recentlyClosed = (items: readonly Incident[], limit: number) =>
  items
    .filter((i) => i.status === "resolved" || i.status === "dismissed")
    .sort((a, b) => (b.updated_at ?? b.created_at).localeCompare(a.updated_at ?? a.created_at))
    .slice(0, limit);

/** Lo que aún espera atención, con lo más antiguo primero. */
export const pendingOldestFirst = (items: readonly Incident[]) =>
  items
    .filter((i) => i.status === "open" || i.status === "in_progress")
    .sort((a, b) => a.created_at.localeCompare(b.created_at));
