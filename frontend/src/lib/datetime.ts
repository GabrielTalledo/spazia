// Formateador único de fecha y hora de la web (FE-95, DLT-021): aplica el formato de hora y de fecha que la persona
// eligió. Ninguna vista arma el suyo; los datos de máquina (claves de día, envíos a la API, exportaciones) no pasan por aquí.
import { useSyncExternalStore } from "react";
import { prefsStore } from "../theme/store";

export const LIMA = "America/Lima";

/** Instante ISO, milisegundos, `Date` o día civil `AAAA-MM-DD` (este no se corre de zona). */
export type Moment = string | number | Date;
type Weekday = "short" | "long";

export interface ClockOptions {
  /** Zona horaria; sin ella rige la del navegador. */
  tz?: string;
  /** Solo para forzar el formato; sin él rige la preferencia. */
  hour12?: boolean;
  seconds?: boolean;
}

export interface DateOptions {
  tz?: string;
  weekday?: Weekday;
  /** `auto` muestra el año solo si no es el que corre. */
  year?: "always" | "auto" | "never";
  now?: number;
  /** Solo para mostrar muestras de cada formato; sin él rige la preferencia. */
  style?: "numeric" | "short" | "long";
}

const CIVIL = /^\d{4}-\d{2}-\d{2}$/;
const cache = new Map<string, Intl.DateTimeFormat>();

function formatter(options: Intl.DateTimeFormatOptions): Intl.DateTimeFormat {
  const key = JSON.stringify(options);
  let found = cache.get(key);
  if (!found) cache.set(key, (found = new Intl.DateTimeFormat("es-PE", options)));
  return found;
}

/** Un día civil se lee al mediodía UTC para que ninguna zona lo mueva. */
function resolve(value: Moment, tz?: string): { date: Date; timeZone?: string } {
  if (typeof value === "string" && CIVIL.test(value)) return { date: new Date(`${value}T12:00:00Z`), timeZone: "UTC" };
  return { date: new Date(value), timeZone: tz };
}

const render = (value: Moment, options: Intl.DateTimeFormatOptions, tz?: string) => {
  const { date, timeZone } = resolve(value, tz);
  return formatter({ ...options, timeZone }).format(date);
};

export const prefersHour12 = () => prefsStore.getSnapshot().hourFormat === "12h";
export const prefersLongDate = () => prefsStore.getSnapshot().dateFormat === "long";

function clockOptions({ hour12 = prefersHour12(), seconds }: ClockOptions): Intl.DateTimeFormatOptions {
  return {
    hour: hour12 ? "numeric" : "2-digit",
    minute: "2-digit",
    ...(seconds ? { second: "2-digit" } : {}),
    hourCycle: hour12 ? "h12" : "h23",
  };
}

/** «16:33» o «4:33 p. m.». */
export const formatClock = (value: Moment, options: ClockOptions = {}) =>
  render(value, clockOptions(options), options.tz);

/** Hora de pared `HH:MM[:SS]` (horarios y programaciones); lo que no tenga esa forma se devuelve igual. */
export function formatWallTime(time: string, hour12?: boolean): string {
  const match = /^(\d{1,2}):(\d{2})/.exec(time);
  if (!match) return time;
  return formatClock(Date.UTC(2024, 0, 1, Number(match[1]), Number(match[2])), { tz: "UTC", hour12 });
}

/** Hora en punto de un eje o una tabla (0 a 23); `compact` omite los minutos en 12 h. */
export function formatHourOfDay(hour: number, { compact = false }: { compact?: boolean } = {}): string {
  const wall = `${String(hour % 24).padStart(2, "0")}:00`;
  if (!prefersHour12()) return wall;
  if (!compact) return formatWallTime(wall);
  return formatter({ hour: "numeric", hourCycle: "h12", timeZone: "UTC" }).format(Date.UTC(2024, 0, 1, hour));
}

/** Sin año, `es-PE` escribe «5/11»; la fecha numérica lleva siempre dos cifras para el día y el mes. */
const padded = (text: string) => text.replace(/\b\d\b/g, "0$&");

function showsYear({ year = "always", now = Date.now(), tz }: DateOptions, value: Moment): boolean {
  if (year !== "auto") return year === "always";
  return render(value, { year: "numeric" }, tz) !== render(now, { year: "numeric" }, tz);
}

/** «30/11/2026», «30 nov. 2026» o «30 de noviembre de 2026», según la preferencia. */
export function formatDate(value: Moment, options: DateOptions = {}): string {
  const style = options.style ?? prefsStore.getSnapshot().dateFormat;
  const numeric = style === "numeric";
  const text = render(
    value,
    {
      ...(options.weekday ? { weekday: options.weekday } : {}),
      day: numeric ? "2-digit" : "numeric",
      month: numeric ? "2-digit" : style === "short" ? "short" : "long",
      ...(showsYear(options, value) ? { year: "numeric" } : {}),
    },
    options.tz,
  );
  return numeric ? padded(text) : text;
}

/** Día sin año: «30/11», «30 nov.» o «30 de noviembre». */
export const formatDayMonth = (value: Moment, options: Omit<DateOptions, "year"> = {}) =>
  formatDate(value, { ...options, year: "never" });

/** Fecha y hora; el año solo aparece cuando no es el que corre, salvo que se pida otra cosa. */
export function formatDateTime(value: Moment, options: DateOptions & ClockOptions = {}): string {
  const date = formatDate(value, { ...options, year: options.year ?? "auto" });
  return `${date}, ${formatClock(value, options)}`;
}

/** Marca de un eje de tiempo: el formato largo se abrevia para que no se encimen las marcas. */
export function formatAxisDate(value: Moment, tz?: string): string {
  const numeric = prefsStore.getSnapshot().dateFormat === "numeric";
  if (numeric) return padded(render(value, { day: "2-digit", month: "2-digit" }, tz));
  return render(value, { day: "numeric", month: "short" }, tz);
}

// Rótulos de calendario: nombran un día, un mes o un año; no son una fecha y no dependen del formato elegido.
export const formatWeekday = (value: Moment, style: Weekday = "long", tz?: string) =>
  render(value, { weekday: style }, tz);
export const formatDayNumber = (value: Moment, tz?: string) => render(value, { day: "numeric" }, tz);
/** Mes abreviado de una ficha de día («dic.»): junto al número evita leer «mar 1» como martes o marzo. */
export const formatMonthShort = (value: Moment, tz?: string) => render(value, { month: "short" }, tz);
/** Mes de una ficha de calendario: con la fecha larga va completo. */
export const formatMonthTag = (value: Moment, tz?: string) =>
  render(value, { month: prefersLongDate() ? "long" : "short" }, tz);
export const formatMonthYear = (value: Moment, tz?: string) => render(value, { month: "long", year: "numeric" }, tz);

/** Horas `HH:MM` escritas dentro de un texto del catálogo (avisos y sugerencias), en el formato elegido. */
export const localizeTimes = (text: string) =>
  prefersHour12() ? text.replace(/\b([01]\d|2[0-3]):[0-5]\d\b/g, (time) => formatWallTime(time)) : text;

const snapshot = () => {
  const { hourFormat, dateFormat } = prefsStore.getSnapshot();
  return `${hourFormat} ${dateFormat}`;
};

/** Suscribe al componente a los dos formatos: al cambiar, se repinta sin recargar. Sirve de dependencia en `useMemo`. */
export const useDateTimeFormat = () => useSyncExternalStore(prefsStore.subscribe, snapshot);
