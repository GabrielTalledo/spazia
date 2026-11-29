// Reglas puras del tablero: rótulos en español, orden de columna, vencimiento y mensajes de rechazo (FE-15, FE-96).
// Base: `tareas/lib/jobs` del prototipo (tablas de rótulo y tono por estado).
import { ApiError, ProblemError } from "../../api/http";
import type { Key, Params } from "../../i18n";
import type { Origin, Priority, WorkEvent, WorkItemDetail, WorkStatus } from "./api";

export const STATUSES: readonly WorkStatus[] = ["todo", "in_progress", "done"];
export const STATUS_KEY: Record<WorkStatus, Key> = {
  todo: "board.status.todo",
  in_progress: "board.status.inProgress",
  done: "board.status.done",
};
export const PRIORITIES: readonly Priority[] = ["high", "medium", "low"];
export const PRIORITY: Record<Priority, { key: Key; tone: "critical" | "warn" | "nodata"; rank: number }> = {
  high: { key: "board.priority.high", tone: "critical", rank: 0 },
  medium: { key: "board.priority.medium", tone: "warn", rank: 1 },
  low: { key: "board.priority.low", tone: "nodata", rank: 2 },
};
export const ORIGINS: readonly Origin[] = ["manual", "alert", "incident", "maintenance_plan"];
export const ORIGIN_KEY: Record<Origin, Key> = {
  manual: "board.origin.manual",
  alert: "board.origin.alert",
  incident: "board.origin.incident",
  maintenance_plan: "board.origin.maintenance",
};

export type BoardItem = WorkItemDetail & { work_item_id: string; spaceId: string };

/** Prioridad descendente y luego fecha límite ascendente; sin fecha, al final (SPEC-029 R1). */
export function sortItems<T extends WorkItemDetail>(items: readonly T[]): T[] {
  return [...items].sort(
    (a, b) =>
      PRIORITY[a.priority].rank - PRIORITY[b.priority].rank ||
      (a.due_on ?? "9999").localeCompare(b.due_on ?? "9999") ||
      a.title.localeCompare(b.title, "es"),
  );
}

const LIMA_DAY = new Intl.DateTimeFormat("en-CA", { timeZone: "America/Lima" });
export const todayLima = (now: number) => LIMA_DAY.format(now);
export const isOverdue = (i: { due_on?: string | null; status: WorkStatus }, now: number) =>
  i.status !== "done" && Boolean(i.due_on) && (i.due_on as string) < todayLima(now);

export const pendingChecks = (i: { checks_total: number; checks_done: number }) =>
  Math.max(0, i.checks_total - i.checks_done);

/** Estado vecino al mover con el teclado; `null` en los extremos. */
export function neighbour(status: WorkStatus, step: -1 | 1): WorkStatus | null {
  return STATUSES[STATUSES.indexOf(status) + step] ?? null;
}

export interface Message {
  key: Key;
  params?: Params;
}

export const statusOf = (error: unknown) => (error instanceof ApiError ? error.status : 0);

const BY_CODE: Record<string, Key> = {
  work_item_closed: "board.problem.closed",
  work_item_already_open: "board.problem.open",
  incident_closed: "board.problem.incidentClosed",
  incident_transition_invalid: "incident.transition",
};
const BY_STATUS: Record<number, Key> = {
  403: "board.problem.scope",
  404: "board.problem.missing",
  422: "board.problem.invalid",
  429: "board.problem.tooMany",
};

/** Traduce el rechazo del servidor sin mostrar nunca su código ni su texto. */
export function problemMessage(error: unknown, ctx: { toDone?: boolean; pending?: number } = {}): Message {
  const status = statusOf(error);
  const code = error instanceof ProblemError ? error.problem.code : undefined;
  if (code && BY_CODE[code]) return { key: BY_CODE[code] };
  if (status === 422 && ctx.toDone && ctx.pending)
    return ctx.pending === 1
      ? { key: "board.problem.checks.one" }
      : { key: "board.problem.checks.other", params: { n: ctx.pending } };
  return { key: BY_STATUS[status] ?? "board.problem.generic" };
}

export const EVENT_KEY: Record<WorkEvent["kind"], Key> = {
  created: "board.history.created",
  status_changed: "board.history.status",
  assignee_changed: "board.history.assignee",
  priority_changed: "board.history.priority",
  due_changed: "board.history.due",
  title_changed: "board.history.titleChange",
  reminder_sent: "board.history.reminder",
  escalated: "board.history.escalated",
  linked_alert: "board.history.linkedAlert",
  linked_incident: "board.history.linkedIncident",
};

const UUID = /[0-9a-f]{8}-[0-9a-f]{4}-/i;
const SILENT: readonly WorkEvent["kind"][] = [
  "created",
  "linked_alert",
  "linked_incident",
  "reminder_sent",
  "escalated",
];

/**
 * Valores «antes y después» del historial en palabras: estados y prioridades se rotulan, los identificadores se omiten
 * y un código desconocido nunca llega a la pantalla.
 */
export function eventValue(kind: WorkEvent["kind"], value: string | null): Message | string | null {
  if (SILENT.includes(kind)) return null;
  if (value === null || value === "") return { key: "board.history.nothing" };
  if (kind === "status_changed") return value in STATUS_KEY ? { key: STATUS_KEY[value as WorkStatus] } : null;
  if (kind === "priority_changed") return value in PRIORITY ? { key: PRIORITY[value as Priority].key } : null;
  return UUID.test(value) ? null : value;
}

/** Líneas de un cuadro de texto como puntos de la lista; `null` si exceden los topes (30 puntos de 120). */
export function parseChecks(text: string): string[] | null {
  const lines = text
    .split("\n")
    .map((l) => l.trim())
    .filter(Boolean);
  return lines.length <= 30 && lines.every((l) => l.length <= 120) ? lines : null;
}
