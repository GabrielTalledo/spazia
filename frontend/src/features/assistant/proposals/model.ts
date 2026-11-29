// Reglas puras de una acción propuesta: estado vigente, tiempo restante, fecha local y error legible (FE-203..205).
import { ApiError, ProblemError } from "../../../api/http";
import type { BadgeTone } from "../../../components/ui/Badge";
import { t, type MessageKey } from "../../../i18n";
import { DEFAULT_TZ } from "../../bookings/hooks";
import type { ProposedAction } from "./api";

export type Status = ProposedAction["status"];

export const TONE: Record<Status, BadgeTone> = {
  pending: "warn",
  confirmed: "ok",
  rejected: "nodata",
  expired: "nodata",
  failed: "critical",
};

/** El servidor vence la propuesta solo al consultarla: pasado el plazo ya no se ofrece confirmar. */
export const statusOf = (action: ProposedAction, now: number): Status =>
  action.status === "pending" && now >= Date.parse(action.expires_at) ? "expired" : action.status;

export function remaining(action: ProposedAction, now: number): string {
  const minutes = Math.floor((Date.parse(action.expires_at) - now) / 60_000);
  return minutes < 1 ? t("assistant.action.remainingSoon") : t("assistant.action.remaining", { n: minutes });
}

const format = (options: Intl.DateTimeFormatOptions) =>
  new Intl.DateTimeFormat("es-PE", { timeZone: DEFAULT_TZ, ...options });
const DAY = format({ weekday: "long", day: "numeric", month: "long" });
const HOUR = format({ hour: "2-digit", minute: "2-digit", hourCycle: "h23" });

/** «sábado, 5 de diciembre · 16:00 a 17:00» en la hora del espacio; entre días distintos nombra los dos. */
export function whenLabel(when: { starts_at: string; ends_at: string }): string {
  const [start, end] = [new Date(when.starts_at), new Date(when.ends_at)];
  const [first, last] = [DAY.format(start), DAY.format(end)];
  if (first === last) return `${first} · ${HOUR.format(start)} a ${HOUR.format(end)}`;
  return `${first}, ${HOUR.format(start)} a ${last}, ${HOUR.format(end)}`;
}

const BY_STATUS: Record<number, MessageKey> = {
  403: "assistant.action.error.forbidden",
  404: "assistant.action.error.gone",
  409: "assistant.action.error.conflict",
  429: "assistant.action.error.rate",
};

export function errorKey(error: unknown): MessageKey {
  // El tope diario de confirmaciones (R19) llega como 429, igual que el límite de ritmo, y se distingue por su código.
  if (error instanceof ProblemError && error.problem.code === "proposal_quota") return "assistant.action.error.quota";
  return (error instanceof ApiError ? BY_STATUS[error.status] : undefined) ?? "assistant.action.error.network";
}
