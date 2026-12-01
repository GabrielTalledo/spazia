// Lógica pura de las alertas (FE-44, RF-12, DLT-015): orden por severidad, resumen, causa en lenguaje de persona,
// acciones permitidas por estado y traducción de los rechazos del servidor. Sin React para probarla aislada.
import type { Key, Params } from "../../i18n";
import type { BadgeTone } from "../../components/ui/Badge";
import type { Alert, AlertRule, AlertSeverity, AlertState } from "./api";

export interface Message {
  key: Key;
  params?: Params;
}

export const SEVERITY = {
  high: { key: "alerts.severity.high", tone: "critical", rank: 3 },
  medium: { key: "alerts.severity.medium", tone: "warn", rank: 2 },
  low: { key: "alerts.severity.low", tone: "nodata", rank: 1 },
} as const satisfies Record<AlertSeverity, { key: Key; tone: BadgeTone; rank: number }>;

export const STATE = {
  open: { key: "alerts.state.open", tone: "critical" },
  acknowledged: { key: "alerts.state.acknowledged", tone: "accent" },
  closing: { key: "alerts.state.closing", tone: "warn" },
  closed: { key: "alerts.state.closed", tone: "ok" },
} as const satisfies Record<AlertState, { key: Key; tone: BadgeTone }>;

/** Alarma local en el nodo del espacio (FE-100, DPR-019): texto y ayuda de cada opción de la regla. */
export const LOCAL_ALARM = {
  none: "alerts.localAlarm.none",
  display: "alerts.localAlarm.display",
  display_sound: "alerts.localAlarm.displaySound",
} as const satisfies Record<AlertRule["local_alarm"], Key>;

/** La regla sin el campo (versiones previas del contrato) equivale a «sin aviso en el lugar». */
export const localAlarmOf = (regla: Pick<AlertRule, "local_alarm"> | undefined): AlertRule["local_alarm"] =>
  regla?.local_alarm && regla.local_alarm in LOCAL_ALARM ? regla.local_alarm : "none";

export const SEVERITIES = ["high", "medium", "low"] as const satisfies readonly AlertSeverity[];
export const STATE_FILTERS = ["active", "open", "acknowledged", "closing", "closed", "all"] as const;
export type StateFilterId = (typeof STATE_FILTERS)[number];

export const STATE_FILTER_KEY = {
  active: "alerts.filter.stateActive",
  open: "alerts.state.open",
  acknowledged: "alerts.state.acknowledged",
  closing: "alerts.state.closing",
  closed: "alerts.state.closed",
  all: "alerts.filter.all",
} as const satisfies Record<StateFilterId, Key>;

/** Duraciones de silencio ofrecidas, dentro del rango del contrato (5 a 480 min). */
export const SILENCE_MINUTES = [15, 30, 60, 120, 240, 480] as const;
export const SILENCE_REASON_MAX = 200;

export const isActive = (a: Alert) => a.state !== "closed";

/** Activas primero; luego la más severa y, a igual severidad, la más reciente. */
export function sortAlerts(alertas: readonly Alert[]): Alert[] {
  return [...alertas].sort(
    (a, b) =>
      Number(isActive(b)) - Number(isActive(a)) ||
      SEVERITY[b.severity].rank - SEVERITY[a.severity].rank ||
      Date.parse(b.opened_at) - Date.parse(a.opened_at),
  );
}

/** La alerta activa más severa: el aviso único del panel. */
export const mostSevere = (alertas: readonly Alert[]): Alert | null => sortAlerts(alertas.filter(isActive))[0] ?? null;

export function summarize(alertas: readonly Alert[]) {
  const activas = alertas.filter(isActive);
  return {
    active: activas.length,
    open: activas.filter((a) => a.state === "open").length,
    high: activas.filter((a) => a.severity === "high").length,
  };
}

export const isSilenced = (a: Alert, ahora: number) =>
  Boolean(a.silenced_until) && Date.parse(a.silenced_until as string) > ahora && a.state !== "closed";

/** Qué acciones admite la alerta (máquina de estados de RF-12; DLT-015: la severidad alta nunca se silencia). */
export function actionsFor(a: Alert) {
  return {
    ack: a.state === "open",
    silence: a.state !== "closed" && a.severity !== "high",
    silenceBlockedByHigh: a.state !== "closed" && a.severity === "high",
    close: a.state !== "closed",
  };
}

export const ageSeconds = (a: Alert, ahora: number) => Math.max(0, (ahora - Date.parse(a.opened_at)) / 1000);

export interface VariableInfo {
  name: string;
  unit: string;
  digits: number;
}

/** Valor con su unidad, en notación local; nunca muestra «null» ni un cero inventado. */
export function formatValue(valor: number | null | undefined, info: VariableInfo | undefined): string | null {
  if (valor === null || valor === undefined || Number.isNaN(valor)) return null;
  const cifra = new Intl.NumberFormat("es-PE", { maximumFractionDigits: info?.digits ?? 1 }).format(valor);
  return info?.unit ? `${cifra} ${info.unit}` : cifra;
}

/** Causa legible: la condición de la regla con su umbral, o la variable si la regla no está disponible. */
export function causeOf(
  a: Alert,
  regla: AlertRule | undefined,
  variable: (codigo: string | null | undefined) => VariableInfo | undefined,
): Message {
  if (regla?.source === "node_silence") return { key: "alerts.cause.nodeSilence" };
  const info = variable(regla?.variable ?? a.variable);
  if (!info) return { key: "alerts.cause.unknown" };
  if (regla) {
    const bajo = formatValue(regla.threshold_low, info);
    const alto = formatValue(regla.threshold_high, info);
    if (regla.operator === "above" && alto)
      return { key: "alerts.cause.above", params: { variable: info.name, limit: alto } };
    if (regla.operator === "below" && bajo)
      return { key: "alerts.cause.below", params: { variable: info.name, limit: bajo } };
    if (regla.operator === "outside" && bajo && alto)
      return { key: "alerts.cause.outside", params: { variable: info.name, low: bajo, high: alto } };
  }
  return { key: "alerts.cause.variable", params: { variable: info.name } };
}

/** Rechazos conocidos del servidor (código estable del problema) a textos del catálogo. */
export const PROBLEM_KEY = {
  alert_not_open: "alerts.problem.notOpen",
  high_severity_never_silenced: "alerts.problem.highNever",
  alert_closed: "alerts.problem.closed",
} as const satisfies Record<string, Key>;

export function problemMessage(status: number, code: string | undefined): Key {
  if (code && code in PROBLEM_KEY) return PROBLEM_KEY[code as keyof typeof PROBLEM_KEY];
  if (status === 409 || status === 412) return "alerts.problem.conflict";
  if (status === 403 || status === 404) return "alerts.problem.forbidden";
  if (status === 400 || status === 422) return "alerts.problem.invalid";
  return "alerts.problem.generic";
}

export function durationMessage(minutos: number): Message {
  if (minutos < 60) return { key: "alerts.minutes", params: { n: minutos } };
  const horas = minutos / 60;
  return horas === 1 ? { key: "alerts.hours.one" } : { key: "alerts.hours.other", params: { n: horas } };
}

/** Coloca en una lista la versión más reciente de una alerta; si ya no cumple el filtro, la retira. */
export function upsertAlert(lista: readonly Alert[], alerta: Alert, cumple: (a: Alert) => boolean): Alert[] {
  const resto = lista.filter((a) => a.alert_id !== alerta.alert_id);
  return cumple(alerta) ? [alerta, ...resto] : resto;
}

/** Lista visible con la alerta abierta por un enlace (Telegram o correo) aunque el filtro actual la excluya (CAMBIO-011). */
export function withFocused(lista: readonly Alert[], enfocada: Alert | undefined): Alert[] {
  if (!enfocada || lista.some((a) => a.alert_id === enfocada.alert_id)) return [...lista];
  return [enfocada, ...lista];
}

/** El filtro del servidor aplicado en el cliente, para actualizar la lista con un evento del flujo. */
export function matchesState(a: Alert, filtro: StateFilterId): boolean {
  if (filtro === "all") return true;
  if (filtro === "active") return isActive(a);
  return a.state === filtro;
}

/** Valida lo que llega por el flujo antes de tocar la caché: un objeto con la forma mínima de una alerta. */
export function asAlert(datos: unknown): Alert | null {
  if (!datos || typeof datos !== "object") return null;
  const d = datos as Partial<Alert>;
  if (typeof d.alert_id !== "string" || typeof d.space_id !== "string") return null;
  if (!d.state || !(d.state in STATE) || !d.severity || !(d.severity in SEVERITY)) return null;
  if (typeof d.opened_at !== "string") return null;
  return d as Alert;
}

/** Pasos de respuesta de una regla (uno por línea) sin la viñeta o el número que la persona haya escrito (CAMBIO-019). */
export const stepLines = (steps: string | null | undefined): string[] =>
  (steps ?? "")
    .split("\n")
    .map((l) => l.trim().replace(/^(\d{1,2}[.)]|[-*•])\s+/, ""))
    .filter(Boolean);
