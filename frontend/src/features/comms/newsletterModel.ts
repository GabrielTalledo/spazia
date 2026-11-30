// Reglas puras de boletines y aprobaciones: borrador, validación, programación en palabras y plazo de 72 h (FE-31, FE-34).
import type { components } from "../../api/schema";
import { t, type Key } from "../../i18n";
import type { NoticeAudience } from "./api";
import { audienceOf, toLocalInput, validRange, type Draft, type Errors } from "./model";
import { formatWallTime } from "../../lib/datetime";

type Schemas = components["schemas"];
export type Newsletter = Schemas["Newsletter"];
export type NewsletterPatch = Schemas["NewsletterPatch"];
export type NewsletterIssue = Schemas["NewsletterIssue"];
export type SendApproval = Schemas["SendApproval"];
export type Frequency = Schemas["NewsletterSchedule"]["frequency"];

/** Audiencia por encima de la cual el envío necesita la aprobación de un administrador (FE-34). */
export const APPROVAL_THRESHOLD = 200;
export const APPROVAL_WINDOW_MS = 72 * 3_600_000;

export interface NewsletterDraft {
  title: string;
  body: string;
  audience: Draft["audience"];
  from: string;
  to: string;
  email: boolean;
  frequency: Frequency;
  weekday: number;
  monthDay: number;
  time: string;
  report: boolean;
}

export function newsletterDraft(n: Newsletter | null): NewsletterDraft {
  return {
    title: n?.title ?? "",
    body: n?.body ?? "",
    audience: n?.audience.kind ?? "space_users",
    from: toLocalInput(n?.audience.from),
    to: toLocalInput(n?.audience.to),
    email: true,
    frequency: n?.schedule.frequency ?? "weekly",
    weekday: n?.schedule.weekday ?? 1,
    monthDay: n?.schedule.day_of_month ?? 1,
    time: n?.schedule.time ?? "09:00",
    report: n?.include_latest_bulletin ?? false,
  };
}

const outside = (text: string, max: number) => !text.trim() || text.trim().length > max;
const TIME = /^([01]\d|2[0-3]):[0-5]\d$/;

export function validateNewsletter(d: NewsletterDraft): Errors {
  const e: Errors = {};
  if (outside(d.title, 120)) e.title = "news.err.title";
  if (outside(d.body, 4000)) e.body = "news.err.body";
  if (!TIME.test(d.time)) e.time = "news.err.time";
  if (d.audience === "reservation_range" && !validRange(d.from, d.to)) e.range = "comms.err.range";
  return e;
}

/** La hora cae en el silencio de 22:00 a 07:00 (DLT-015). */
export const isQuiet = (time: string) => TIME.test(time) && (time >= "22:00" || time < "07:00");

export function scheduleOf(d: Pick<NewsletterDraft, "frequency" | "weekday" | "monthDay" | "time">) {
  return d.frequency === "weekly"
    ? { frequency: d.frequency, weekday: d.weekday, time: d.time }
    : { frequency: d.frequency, day_of_month: d.monthDay, time: d.time };
}

export const weekdayKey = (day: number) => `news.weekday.${day}` as Key;

export function scheduleText(s: Newsletter["schedule"]): string {
  const time = formatWallTime(s.time);
  return s.frequency === "weekly"
    ? t("news.when.weekly", { day: t(weekdayKey(s.weekday ?? 1)), time })
    : t("news.when.monthly", { day: s.day_of_month ?? 1, time });
}

/** Contenido que se escribe; la audiencia ya está validada por `validateNewsletter`. */
export function newsletterBody(d: NewsletterDraft) {
  return {
    title: d.title.trim(),
    body: d.body.trim(),
    audience: audienceOf(d as unknown as Draft) as NoticeAudience,
    schedule: scheduleOf(d),
    include_latest_bulletin: d.report,
  };
}

/** Horas enteras que quedan antes de que una solicitud pendiente venza; 0 si falta menos de una. */
export const hoursLeft = (requestedAt: string, now: number) =>
  Math.max(0, Math.floor((Date.parse(requestedAt) + APPROVAL_WINDOW_MS - now) / 3_600_000));

export const ISSUE_TONE = {
  pending_approval: "warn",
  sending: "accent",
  sent: "ok",
  rejected: "critical",
  expired: "nodata",
  cancelled: "nodata",
} as const;

export const APPROVAL_TONE = { pending: "warn", approved: "ok", rejected: "critical", expired: "nodata" } as const;
