// Horario de un intervalo en la zona del espacio. Funciones puras. Base: lib/horario del MVP (rangeLabel y duración
// desde los instantes, para que un tramo que cruza la medianoche no dé duraciones negativas), sin hora fija de Lima.
import { t } from "../../i18n";
import { addDays, formatTime, wallTime, zonedInstant, zoneDate } from "../bookings/model";

export const durationMin = (fromMs: number, toMs: number) => Math.max(0, Math.round((toMs - fromMs) / 60_000));

/** Días civiles que separan el fin del inicio en la zona dada. */
export function dayOffset(fromMs: number, toMs: number, tz: string): number {
  const a = Date.parse(`${zoneDate(fromMs, tz)}T00:00:00Z`);
  const b = Date.parse(`${zoneDate(toMs, tz)}T00:00:00Z`);
  return Math.round((b - a) / 86_400_000);
}

/** Mes abreviado en minúsculas («dic.») de una fecha civil. */
export const monthShort = (date: string) =>
  new Intl.DateTimeFormat("es-PE", { month: "short", timeZone: "UTC" })
    .format(Date.parse(`${date}T12:00:00Z`))
    .toLocaleLowerCase("es-PE");

export function rangeLabel(fromMs: number, toMs: number, tz: string, hour12: boolean): string {
  const from = formatTime(new Date(fromMs).toISOString(), tz, hour12);
  const to = formatTime(new Date(toMs).toISOString(), tz, hour12);
  const base = t("bookings.summary.range", { from, to });
  const dias = dayOffset(fromMs, toMs, tz);
  return dias > 0 ? `${base} ${t("events.nextDays", { n: dias })}` : base;
}

export interface Segment {
  startMin: number;
  endMin: number;
  continuesBefore: boolean;
  continuesAfter: boolean;
}

/** Tramo de un intervalo que cae en un día civil, en minutos de pared; nulo si no toca ese día. */
export function segmentOnDay(item: { fromMs: number; toMs: number }, date: string, tz: string): Segment | null {
  const inicio = Date.parse(zonedInstant(date, "00:00", tz));
  const fin = Date.parse(zonedInstant(addDays(date, 1), "00:00", tz));
  if (item.toMs <= inicio || item.fromMs >= fin) return null;
  const minutos = (ms: number) => {
    const [h, m] = wallTime(new Date(ms).toISOString(), tz).split(":").map(Number);
    return h * 60 + m;
  };
  return {
    startMin: item.fromMs <= inicio ? 0 : minutos(item.fromMs),
    endMin: item.toMs >= fin ? 1440 : minutos(item.toMs),
    continuesBefore: item.fromMs < inicio,
    continuesAfter: item.toMs > fin,
  };
}
