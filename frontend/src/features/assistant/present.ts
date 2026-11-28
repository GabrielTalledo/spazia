// Piezas puras para presentar resultados de herramientas (FE-74, FE-96): el modelo de vista y los formatos en hora del
// espacio. Los códigos internos se traducen o se omiten; un valor ausente se dice «Sin dato» y nunca es cero (INV-03).
import { t, type MessageKey } from "../../i18n";
import { formatNumber, variableName } from "../../routes/panel/lib/format";
import { DEFAULT_TZ } from "../bookings/hooks";

export interface Fact {
  label: string;
  value: string;
}
export interface ResultModel {
  facts?: Fact[];
  table?: { columns: string[]; rows: string[][] };
  notes?: string[];
}
export interface VariableInfo {
  unit: string;
  digits: number;
}
export type Lookup = (code: string) => VariableInfo | undefined;

const format = (options: Intl.DateTimeFormatOptions) =>
  new Intl.DateTimeFormat("es-PE", { timeZone: DEFAULT_TZ, hour12: false, ...options });
const CLOCK = format({ hour: "2-digit", minute: "2-digit" });
const DAY = format({ day: "numeric", month: "short" });
const MOMENT = format({ day: "numeric", month: "short", hour: "2-digit", minute: "2-digit" });
const WEEKDAYS = format({ weekday: "long" });

export const clock = (iso: string) => CLOCK.format(new Date(iso));
export const moment = (iso: string) => MOMENT.format(new Date(iso));
/** Día de un instante en hora del espacio, para rótulos de eje. */
export const dayOf = (iso: string) => DAY.format(new Date(iso));
export const range = (start: string, end: string) => `${moment(start)} – ${clock(end)}`;
/** Fecha de calendario (AAAA-MM-DD) sin corrimiento por zona. */
export const day = (date: string) => DAY.format(new Date(`${date.slice(0, 10)}T12:00:00-05:00`));
/** Día de la semana ISO (1 = lunes); el 1 de enero de 2024 fue lunes. */
export const weekday = (iso: number) => WEEKDAYS.format(new Date(Date.UTC(2024, 0, iso, 17)));
export const hourLabel = (hour: number) => `${String(hour).padStart(2, "0")}:00`;

export const missing = () => t("assistant.data.missing");
export const count = (value: number | null | undefined, digits = 1) =>
  value === null || value === undefined ? missing() : formatNumber(value, digits);
export const percent = (fraction: number | null | undefined) =>
  fraction === null || fraction === undefined ? missing() : `${formatNumber(fraction * 100, 0)} %`;

export function measure(value: number | null | undefined, info: VariableInfo | undefined): string {
  if (value === null || value === undefined) return missing();
  const figure = formatNumber(value, info?.digits ?? 1);
  return info?.unit ? `${figure} ${info.unit}` : figure;
}

export const named = (code: string) => (code === "occupancy" ? t("assistant.data.occupancy") : variableName(code));

/** Traduce un código con la tabla dada; si no se conoce, no se muestra el código. */
export function translate(table: Record<string, MessageKey>, code: string | null | undefined): string {
  return code && Object.hasOwn(table, code) ? t(table[code] as MessageKey) : missing();
}

export const fact = (label: MessageKey, value: string): Fact => ({ label: t(label), value });

export function tableOf(columns: MessageKey[], rows: string[][]): ResultModel {
  return rows.length === 0
    ? { notes: [t("assistant.data.empty")] }
    : { table: { columns: columns.map((c) => t(c)), rows } };
}
