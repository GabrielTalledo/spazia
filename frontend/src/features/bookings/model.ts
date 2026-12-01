// Lógica pura de reservas (RF-10, NE-02): días y horas en la zona del espacio, duraciones válidas por política,
// plazos de cancelación y traducción de los rechazos del servidor a textos del catálogo. Sin acceso a la red.
import type { Key, Params } from "../../i18n";
import {
  BookingError,
  type BookingPolicy,
  type ConditionCode,
  type Reservation,
  type SeverityLevel,
  type Slot,
  type SlotStatus,
} from "./api";
import { formatClock, formatDayMonth, formatDayNumber, formatMonthShort, formatWeekday } from "../../lib/datetime";

export type Tone = "ok" | "warn" | "critical" | "nodata" | "accent";
export const DAY_MS = 86_400_000;

// ---------- Fechas en la zona del espacio ----------

/** Día civil (AAAA-MM-DD) de un instante en la zona dada. */
export function zoneDate(ms: number, tz: string): string {
  return new Intl.DateTimeFormat("en-CA", { timeZone: tz, year: "numeric", month: "2-digit", day: "2-digit" }).format(
    ms,
  );
}

/** Suma días a una fecha civil sin pasar por la zona local. */
export function addDays(fecha: string, n: number): string {
  const [a, m, d] = fecha.split("-").map(Number);
  return new Date(Date.UTC(a, m - 1, d + n)).toISOString().slice(0, 10);
}

/** Desfase de la zona en milisegundos para un instante (positivo al este de Greenwich). */
export function tzOffset(ms: number, tz: string): number {
  const partes = new Intl.DateTimeFormat("en-US", {
    timeZone: tz,
    hourCycle: "h23",
    year: "numeric",
    month: "2-digit",
    day: "2-digit",
    hour: "2-digit",
    minute: "2-digit",
    second: "2-digit",
  }).formatToParts(ms);
  const v = (tipo: string) => Number(partes.find((p) => p.type === tipo)?.value);
  const pared = Date.UTC(v("year"), v("month") - 1, v("day"), v("hour"), v("minute"), v("second"));
  return pared - Math.floor(ms / 1000) * 1000;
}

/** Instante ISO de una hora de pared (`HH:MM`) de un día civil en la zona del espacio. */
export function zonedInstant(fecha: string, hora: string, tz: string): string {
  const [a, m, d] = fecha.split("-").map(Number);
  const [h, min] = hora.split(":").map(Number);
  const pared = Date.UTC(a, m - 1, d, h, min);
  let ms = pared - tzOffset(pared, tz);
  ms = pared - tzOffset(ms, tz);
  return new Date(ms).toISOString();
}

/** Hora de pared `HH:MM` de un instante en la zona. */
export function wallTime(iso: string, tz: string): string {
  return new Intl.DateTimeFormat("en-GB", {
    timeZone: tz,
    hour: "2-digit",
    minute: "2-digit",
    hourCycle: "h23",
  }).format(Date.parse(iso));
}

export const formatTime = (iso: string, tz: string, hour12: boolean): string => formatClock(iso, { tz, hour12 });

/** Rótulo de una fecha civil: «long» y «short» llevan el día de la semana y siguen el formato de fecha elegido. */
export function formatDay(fecha: string, estilo: "short" | "long" | "weekday" | "number" | "month" = "long"): string {
  if (estilo === "weekday") return formatWeekday(fecha, "short");
  if (estilo === "month") return formatMonthShort(fecha);
  if (estilo === "number") return formatDayNumber(fecha);
  return formatDayMonth(fecha, { weekday: estilo });
}

/** Días ofrecidos para reservar: hoy y los siguientes que permite la política (tope visual de 14). */
export function bookableDays(hoy: string, maxAdvanceDays: number, tope = 14): string[] {
  const n = Math.max(0, Math.min(tope, maxAdvanceDays));
  return Array.from({ length: n + 1 }, (_, i) => addDays(hoy, i));
}

// ---------- Franjas ----------

export const SLOT_TONE: Record<SlotStatus, Tone> = {
  free: "ok",
  reserved: "nodata",
  closed: "warn",
  event: "accent",
  outside_hours: "nodata",
};

export const LEVEL_TONE: Record<SeverityLevel, Tone> = {
  low: "ok",
  moderate: "warn",
  high: "critical",
  very_high: "critical",
  extreme: "critical",
};
const ORDEN: SeverityLevel[] = ["low", "moderate", "high", "very_high", "extreme"];

const minutos = (s: Slot) => (Date.parse(s.ends_at) - Date.parse(s.starts_at)) / 60_000;

/**
 * Cantidades de franjas consecutivas libres que se pueden tomar desde `inicio` respetando la duración mínima
 * y máxima de la política (FE-08). Vacío si la franja no está libre o no alcanza el mínimo.
 */
export function durationOptions(slots: Slot[], inicio: number, policy: BookingPolicy): number[] {
  const opciones: number[] = [];
  let total = 0;
  for (let i = inicio; i < slots.length; i++) {
    const s = slots[i];
    if (s.status !== "free") break;
    if (i > inicio && s.starts_at !== slots[i - 1].ends_at) break;
    total += minutos(s);
    if (policy.max_minutes > 0 && total > policy.max_minutes) break;
    if (total >= policy.min_minutes) opciones.push(i - inicio + 1);
  }
  return opciones;
}

/** Nivel esperado más exigente del tramo elegido; nulo si ninguna franja tiene dato suficiente. */
export function worstLevel(slots: Slot[], inicio: number, cantidad: number): SeverityLevel | null {
  let peor = -1;
  for (const s of slots.slice(inicio, inicio + cantidad)) {
    const nivel = s.expected_condition?.level;
    if (nivel) peor = Math.max(peor, ORDEN.indexOf(nivel));
  }
  return peor < 0 ? null : ORDEN[peor];
}

// ---------- Condiciones por variable y horarios sugeridos (CAMBIO-021) ----------

export const CONDITION_CODES: ConditionCode[] = ["uv_index", "temperature", "relative_humidity"];

export const variableOf = (s: Slot, code: ConditionCode) =>
  s.expected_condition?.variables?.find((v) => v.variable === code);

/** Variables que el espacio informa en sus franjas, en orden fijo; las no habilitadas nunca llegan. */
export const conditionCodes = (slots: Slot[]): ConditionCode[] =>
  CONDITION_CODES.filter((c) => slots.some((s) => variableOf(s, c)));

export type SuggestionKind = "uv" | "temperature" | "combined";

export interface Suggestion {
  kind: SuggestionKind;
  /** Índice de la franja sugerida; nulo si no hay historial suficiente para sugerir. */
  index: number | null;
  /** Franjas consecutivas evaluadas: la duración mínima que permite la política. */
  count: number;
  value: number | null;
  level: SeverityLevel | null;
}

const menor = (a: number[], b: number[]) => {
  const i = a.findIndex((x, k) => x !== b[k]);
  return i >= 0 && a[i] < b[i];
};

/**
 * Franjas del día con menor UV, menor temperatura y mejor combinado. Solo compiten las libres, futuras y con una
 * duración válida; cada una se evalúa por la peor hora de su duración mínima y, sin dato en alguna, queda fuera.
 * Sin candidatas devuelve una lista vacía. En empate gana la más temprana.
 */
export function suggestSlots(slots: Slot[], ahora: number, policy: BookingPolicy): Suggestion[] {
  const candidatas = slots.flatMap((s, i) => {
    if (s.status !== "free" || Date.parse(s.starts_at) <= ahora) return [];
    const count = durationOptions(slots, i, policy)[0];
    return count ? [{ i, count, tramo: slots.slice(i, i + count) }] : [];
  });
  const codes = conditionCodes(slots);
  if (candidatas.length === 0 || codes.length === 0) return [];

  const peorValor = (tramo: Slot[], code: ConditionCode) => {
    const valores = tramo.map((s) => variableOf(s, code)?.value);
    return valores.every((v) => typeof v === "number") ? Math.max(...(valores as number[])) : null;
  };
  const rango = (l: SeverityLevel | null | undefined) => (l ? ORDEN.indexOf(l) : 0);
  const peorNivel = (niveles: (SeverityLevel | null | undefined)[]) =>
    niveles.some(Boolean) ? ORDEN[Math.max(...niveles.map(rango))] : null;

  const elegir = (
    kind: SuggestionKind,
    code: ConditionCode | null,
    puntaje: (tramo: Slot[]) => number[] | null,
  ): Suggestion => {
    let mejor: { i: number; count: number; tramo: Slot[]; p: number[] } | null = null;
    for (const c of candidatas) {
      const p = puntaje(c.tramo);
      if (p && (!mejor || menor(p, mejor.p))) mejor = { ...c, p };
    }
    if (!mejor) return { kind, index: null, count: 0, value: null, level: null };
    const level = peorNivel(mejor.tramo.map((s) => (code ? variableOf(s, code)?.level : s.expected_condition?.level)));
    return { kind, index: mejor.i, count: mejor.count, value: code ? mejor.p[0] : null, level };
  };
  const porVariable = (code: ConditionCode) => (tramo: Slot[]) => {
    const v = peorValor(tramo, code);
    return v === null ? null : [v];
  };

  const lista: Suggestion[] = [];
  if (codes.includes("uv_index")) lista.push(elegir("uv", "uv_index", porVariable("uv_index")));
  if (codes.includes("temperature")) lista.push(elegir("temperature", "temperature", porVariable("temperature")));
  lista.push(
    elegir("combined", null, (tramo) => {
      if (tramo.some((s) => !s.expected_condition?.level)) return null;
      const suma = tramo.reduce((t, s) => t + codes.reduce((u, c) => u + rango(variableOf(s, c)?.level), 0), 0);
      return [
        Math.max(...tramo.map((s) => rango(s.expected_condition?.level))),
        suma / tramo.length,
        peorValor(tramo, "uv_index") ?? 0,
        peorValor(tramo, "temperature") ?? 0,
      ];
    }),
  );
  return lista;
}

// ---------- Reservas ----------

export interface CancelState {
  allowed: boolean;
  reason?: Key;
}

/** Quién puede cancelar y hasta cuándo (FE-03): la persona, antes del plazo; el personal, mientras esté vigente. */
export function cancelState(
  r: Reservation,
  ahora: number,
  plazoMin: number | undefined,
  personal: boolean,
): CancelState {
  if (r.status !== "confirmed") return { allowed: false };
  if (Date.parse(r.ends_at) <= ahora) return { allowed: false };
  if (personal) return { allowed: true };
  if (plazoMin === undefined) return { allowed: true };
  const limite = Date.parse(r.starts_at) - plazoMin * 60_000;
  return ahora < limite ? { allowed: true } : { allowed: false, reason: "bookings.cancel.deadlinePassed" };
}

/** Próximas (vigentes y por venir) primero por fecha; el historial, del más reciente al más antiguo. */
export function splitMine(lista: Reservation[], ahora: number): { upcoming: Reservation[]; past: Reservation[] } {
  const proximas = lista
    .filter((r) => r.status === "confirmed" && Date.parse(r.ends_at) > ahora)
    .sort((a, b) => Date.parse(a.starts_at) - Date.parse(b.starts_at));
  const ids = new Set(proximas.map((r) => r.reservation_id));
  const pasadas = lista
    .filter((r) => !ids.has(r.reservation_id))
    .sort((a, b) => Date.parse(b.starts_at) - Date.parse(a.starts_at));
  return { upcoming: proximas, past: pasadas };
}

// ---------- Rechazos del servidor ----------

export interface Message {
  key: Key;
  params?: Params;
}

const POR_CODIGO: Record<string, Key> = {
  slot_taken: "bookings.error.slotTaken",
  outside_hours: "bookings.error.outsideHours",
  policy_max_active: "bookings.error.maxActive",
  policy_max_daily: "bookings.error.maxDaily",
  policy_advance: "bookings.error.advance",
  policy_duration: "bookings.error.duration",
  party_size_invalid: "bookings.error.partySize",
  cancel_deadline_passed: "bookings.error.cancelDeadline",
  reservation_not_active: "bookings.error.notActive",
  // F5: lista de espera, series e inscripciones (SPEC-025).
  waitlist_offer_pending: "bookings.error.offerPending",
  slot_available: "bookings.error.slotAvailable",
  seats_available: "bookings.error.seatsAvailable",
  already_waiting: "bookings.error.alreadyWaiting",
  waitlist_disabled: "bookings.error.waitlistDisabled",
  slot_started: "bookings.error.slotStarted",
  waitlist_offer_expired: "bookings.error.offerExpired",
  waitlist_not_offered: "bookings.error.notOffered",
  waitlist_closed: "bookings.error.waitlistClosed",
  series_too_long: "bookings.error.seriesTooLong",
  series_rule_invalid: "bookings.error.seriesRule",
  series_no_occurrence: "bookings.error.seriesNone",
  series_not_active: "bookings.error.seriesNotActive",
  check_in_not_allowed: "bookings.error.checkInNotAllowed",
  event_full: "bookings.error.eventFull",
  already_registered: "bookings.error.alreadyRegistered",
  registration_closed: "bookings.error.registrationClosed",
  event_started: "bookings.error.eventStarted",
  already_cancelled: "bookings.error.alreadyCancelled",
  event_not_finished: "bookings.error.eventNotFinished",
};

/** Traduce cualquier rechazo a un texto del catálogo que dice qué hacer; nunca muestra el texto crudo del servidor. */
export function describeError(e: unknown, policy?: BookingPolicy, capacidad?: number): Message {
  if (!(e instanceof BookingError)) return { key: "bookings.error.network" };
  const codigo = e.problem.code;
  const clave = codigo ? POR_CODIGO[codigo] : undefined;
  if (clave === "bookings.error.maxActive" && policy)
    return { key: "bookings.error.maxActiveN", params: { n: policy.max_active_per_user } };
  if (clave === "bookings.error.maxDaily" && policy?.max_per_day_per_user)
    return { key: "bookings.error.maxDailyN", params: { n: policy.max_per_day_per_user } };
  if (clave === "bookings.error.advance" && policy)
    return { key: "bookings.error.advanceN", params: { n: policy.max_advance_days } };
  if (clave === "bookings.error.duration" && policy)
    return { key: "bookings.error.durationN", params: { min: policy.min_minutes, max: policy.max_minutes } };
  if (clave === "bookings.error.partySize" && capacidad)
    return { key: "bookings.error.partySizeN", params: { n: capacidad } };
  if (clave) return { key: clave };
  if (e.status === 401) return { key: "bookings.error.session" };
  if (e.status === 403) return { key: "bookings.error.forbidden" };
  if (e.status === 404) return { key: "bookings.error.notFound" };
  if (e.status === 409) return { key: "bookings.error.slotTaken" };
  if (e.status === 400) return { key: "bookings.error.invalid" };
  return { key: "bookings.error.network" };
}

/** Campos señalados por el servidor (400), para marcar el control sin mostrar su nombre interno. */
export function fieldIssues(e: unknown): Set<string> {
  if (!(e instanceof BookingError)) return new Set();
  return new Set((e.problem.errors ?? []).map((x) => x.field));
}

// ---------- Validación en línea (el servidor sigue siendo la autoridad) ----------

export type PolicyField = Exclude<keyof BookingPolicy, "waitlist_enabled" | "check_in_required">;

export function validatePolicy(p: BookingPolicy): Partial<Record<PolicyField, Message>> {
  const e: Partial<Record<PolicyField, Message>> = {};
  const rango = (k: PolicyField, v: number | undefined, lo: number, hi: number) => {
    if (v === undefined || !Number.isInteger(v) || v < lo || v > hi)
      e[k] = { key: "bookings.policy.range", params: { lo, hi } };
  };
  // Mismos límites que valida el servidor; aquí solo adelantan el aviso.
  rango("slot_minutes", p.slot_minutes, 1, 1440);
  rango("min_minutes", p.min_minutes, 1, 32767);
  rango("max_minutes", p.max_minutes, 1, 32767);
  rango("max_advance_days", p.max_advance_days, 0, 366);
  rango("max_active_per_user", p.max_active_per_user, 1, 1000);
  if (p.max_per_day_per_user !== undefined) rango("max_per_day_per_user", p.max_per_day_per_user, 1, 1000);
  rango("cancel_deadline_minutes", p.cancel_deadline_minutes, 0, 32767);
  rango("no_show_release_minutes", p.no_show_release_minutes, 0, 32767);
  if (p.waitlist_offer_minutes !== undefined) rango("waitlist_offer_minutes", p.waitlist_offer_minutes, 5, 1440);
  if (!e.min_minutes && !e.slot_minutes && p.min_minutes % p.slot_minutes !== 0)
    e.min_minutes = { key: "bookings.policy.multiple", params: { n: p.slot_minutes } };
  if (!e.max_minutes && !e.slot_minutes && p.max_minutes % p.slot_minutes !== 0)
    e.max_minutes = { key: "bookings.policy.multiple", params: { n: p.slot_minutes } };
  if (!e.min_minutes && !e.max_minutes && p.min_minutes > p.max_minutes)
    e.max_minutes = { key: "bookings.policy.minMax" };
  return e;
}

export interface ClosureDraft {
  date: string;
  from: string;
  toDate: string;
  to: string;
  description: string;
}

export function validateClosure(
  c: ClosureDraft,
  tz: string,
  ahora: number,
): Partial<Record<"range" | "description", Key>> {
  const e: Partial<Record<"range" | "description", Key>> = {};
  if (!c.date || !c.from || !c.toDate || !c.to) e.range = "bookings.closure.rangeMissing";
  else {
    const inicio = Date.parse(zonedInstant(c.date, c.from, tz));
    const fin = Date.parse(zonedInstant(c.toDate, c.to, tz));
    if (!(fin > inicio)) e.range = "bookings.closure.rangeOrder";
    else if (fin <= ahora) e.range = "bookings.closure.rangePast";
  }
  const texto = c.description.trim();
  if (texto.length < 1 || texto.length > 500) e.description = "bookings.closure.descriptionLength";
  return e;
}

/** Duración legible: «45 min», «1 h», «1 h 30 min». */
export function spanParams(min: number): Message {
  const h = Math.floor(min / 60);
  const m = min % 60;
  if (h === 0) return { key: "bookings.span.min", params: { m } };
  if (m === 0) return { key: "bookings.span.h", params: { h } };
  return { key: "bookings.span.hm", params: { h, m } };
}
