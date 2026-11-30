// Lógica pura del calendario (IND-18): vistas mes, semana y día, rango visible en la zona del espacio, elementos que
// devuelve el servidor y reparto en columnas de los que se superponen. Sin acceso a la red.
import { t } from "../../i18n";
import { addDays, formatDay, zonedInstant } from "../bookings/model";
import { isoWeekday } from "../bookings/series";
import type { SpaceCalendar } from "./api";
import type { Segment } from "./schedule";

export type CalendarView = "month" | "week" | "day";
export const CALENDAR_VIEWS: CalendarView[] = ["month", "week", "day"];

export const weekStart = (date: string) => addDays(date, 1 - isoWeekday(date));

/** Días que se dibujan: del mes, solo las semanas de lunes a domingo que lo tocan (4 a 6, bajo el límite de 62 días). */
export function visibleDays(view: CalendarView, anchor: string): string[] {
  if (view === "day") return [anchor];
  const primero = `${anchor.slice(0, 7)}-01`;
  const inicio = weekStart(view === "week" ? anchor : primero);
  let largo = view === "week" ? 7 : 28;
  while (view === "month" && addDays(inicio, largo) < addMonths(primero, 1)) largo += 7;
  return Array.from({ length: largo }, (_, i) => addDays(inicio, i));
}

/** Suma meses conservando el día del mes cuando existe (31 de enero + 1 = 28 o 29 de febrero). */
export function addMonths(date: string, n: number): string {
  const [a, m, d] = date.split("-").map(Number);
  const ultimo = new Date(Date.UTC(a, m - 1 + n + 1, 0)).getUTCDate();
  return new Date(Date.UTC(a, m - 1 + n, Math.min(d, ultimo))).toISOString().slice(0, 10);
}

export function navigate(view: CalendarView, anchor: string, step: -1 | 1): string {
  if (view === "month") return addMonths(anchor, step);
  return addDays(anchor, view === "week" ? 7 * step : step);
}

export function visibleRange(view: CalendarView, anchor: string, tz: string): { from: string; to: string } {
  const dias = visibleDays(view, anchor);
  return { from: zonedInstant(dias[0], "00:00", tz), to: zonedInstant(addDays(dias[dias.length - 1], 1), "00:00", tz) };
}

/** Periodo que nombra el título: el mes sin los días vecinos de la rejilla, la semana o el día. */
export function periodRange(view: CalendarView, anchor: string, tz: string): { from: string; to: string } {
  if (view !== "month") return visibleRange(view, anchor, tz);
  const primero = `${anchor.slice(0, 7)}-01`;
  return { from: zonedInstant(primero, "00:00", tz), to: zonedInstant(addMonths(primero, 1), "00:00", tz) };
}

const utc = (date: string, o: Intl.DateTimeFormatOptions) =>
  new Intl.DateTimeFormat("es-PE", { ...o, timeZone: "UTC" }).format(Date.parse(`${date}T12:00:00Z`));

export function rangeTitle(view: CalendarView, anchor: string): string {
  if (view === "month") return utc(anchor, { month: "long", year: "numeric" });
  if (view === "day") return formatDay(anchor, "long");
  const dias = visibleDays("week", anchor);
  return t("events.range.week", {
    from: utc(dias[0], { day: "numeric", month: "short" }),
    to: utc(dias[6], { day: "numeric", month: "short", year: "numeric" }),
  });
}

export type ItemKind = "event" | "mine" | "reservation" | "closure";

export interface CalItem {
  key: string;
  kind: ItemKind;
  fromMs: number;
  toMs: number;
  /** Título propio (cierres y eventos); las reservas ajenas nunca traen datos de nadie (INV-05). */
  title: string | null;
  eventId?: string;
}

export function toItems(calendar: SpaceCalendar | undefined): CalItem[] {
  return (calendar?.items ?? [])
    .map((i, n): CalItem => {
      const kind: ItemKind = i.kind === "reservation" ? (i.mine ? "mine" : "reservation") : i.kind;
      return {
        key: `${kind}-${i.event_id ?? i.reservation_id ?? n}-${i.starts_at}`,
        kind,
        fromMs: Date.parse(i.starts_at),
        toMs: Date.parse(i.ends_at),
        title: i.title ?? null,
        eventId: i.event_id ?? undefined,
      };
    })
    .sort((a, b) => a.fromMs - b.fromMs || a.toMs - b.toMs);
}

/** Cuántos elementos de cada tipo tocan el periodo y qué reservas y cierres de ese periodo aún no terminan. */
export function summarize(
  items: CalItem[],
  period: { from: string; to: string },
  now: number,
): { counts: Record<ItemKind, number>; coming: CalItem[] } {
  const desde = Date.parse(period.from);
  const hasta = Date.parse(period.to);
  const dentro = items.filter((i) => i.fromMs < hasta && i.toMs > desde);
  const counts: Record<ItemKind, number> = { event: 0, mine: 0, reservation: 0, closure: 0 };
  for (const i of dentro) counts[i.kind] += 1;
  return { counts, coming: dentro.filter((i) => i.kind !== "event" && i.toMs > now) };
}

/** Horas que muestra la rejilla: de 6 a 23, ampliadas si algo cae fuera. */
export function gridBounds(segments: Segment[]): { startMin: number; endMin: number } {
  let startMin = 360;
  let endMin = 1380;
  for (const s of segments) {
    startMin = Math.min(startMin, Math.floor(s.startMin / 60) * 60);
    endMin = Math.max(endMin, Math.ceil(s.endMin / 60) * 60);
  }
  return { startMin, endMin };
}

/** Columna de cada tramo y total de columnas de su grupo, para que los superpuestos se vean lado a lado. */
export function lanes(segments: { startMin: number; endMin: number }[]): { lane: number; of: number }[] {
  const out = segments.map(() => ({ lane: 0, of: 1 }));
  const orden = segments
    .map((_, i) => i)
    .sort((a, b) => segments[a].startMin - segments[b].startMin || segments[a].endMin - segments[b].endMin);
  let grupo: number[] = [];
  let fines: number[] = [];
  let finGrupo = -1;
  const cerrar = () => {
    for (const i of grupo) out[i].of = fines.length;
    grupo = [];
    fines = [];
  };
  for (const i of orden) {
    const s = segments[i];
    if (s.startMin >= finGrupo) cerrar();
    let lane = fines.findIndex((f) => f <= s.startMin);
    if (lane < 0) lane = fines.length;
    fines[lane] = s.endMin;
    out[i].lane = lane;
    grupo.push(i);
    finGrupo = Math.max(finGrupo, s.endMin);
  }
  cerrar();
  return out;
}
