// Reglas puras de Comunicaciones: estado de un aviso, validación del formulario, hora de Lima y variables (FE-28, FE-29, FE-33).
import type { Key } from "../../i18n";
import type { Notice, NoticeAudience, NoticeKind, TemplateWrite, VariableName } from "./api";

export const KINDS: NoticeKind[] = ["info", "closure", "maintenance", "event"];
export const KIND_LABEL: Record<NoticeKind, Key> = {
  info: "comms.kind.info",
  closure: "comms.kind.closure",
  maintenance: "comms.kind.maintenance",
  event: "comms.kind.event",
};
export const VARIABLES: VariableName[] = [
  "space_name",
  "date",
  "start_time",
  "end_time",
  "reason",
  "alternative_space",
  "contact",
];
const camel = (s: string) => s.replace(/_([a-z])/g, (_, c: string) => c.toUpperCase());
export const variableLabel = (v: string): Key => `comms.var.${camel(v)}` as Key;

export type NoticeState = "draft" | "active" | "expired" | "archived";
export function noticeState(n: Pick<Notice, "status" | "expires_at">, now: number): NoticeState {
  if (n.status !== "published") return n.status;
  return n.expires_at && Date.parse(n.expires_at) <= now ? "expired" : "active";
}
export const STATE_TONE = { draft: "outline", active: "ok", expired: "nodata", archived: "nodata" } as const;

// Perú no usa horario de verano: la hora de Lima es siempre UTC-5.
const OFFSET = "-05:00";
const LOCAL = new Intl.DateTimeFormat("sv-SE", { timeZone: "America/Lima", dateStyle: "short", timeStyle: "short" });
/** Instante ISO a valor de un campo `datetime-local` en hora de Lima. */
export const toLocalInput = (iso: string | null | undefined) =>
  iso ? LOCAL.format(new Date(iso)).replace(" ", "T") : "";
export const fromLocalInput = (value: string) => new Date(`${value}:00${OFFSET}`).toISOString();

const SHOWN = new Intl.DateTimeFormat("es-PE", {
  timeZone: "America/Lima",
  day: "numeric",
  month: "short",
  hour: "2-digit",
  minute: "2-digit",
  hour12: false,
});
export const formatInstant = (iso: string) => SHOWN.format(new Date(iso));

export type AudienceChoice = "board" | NoticeAudience["kind"];
export interface Draft {
  kind: NoticeKind;
  title: string;
  body: string;
  expires: string;
  audience: AudienceChoice;
  from: string;
  to: string;
  email: boolean;
  templateId: string;
  variables: Record<string, string>;
}

export function draftFrom(n: Notice | null): Draft {
  return {
    kind: n?.kind ?? "info",
    title: n?.title ?? "",
    body: n?.body ?? "",
    expires: toLocalInput(n?.expires_at),
    audience: n?.audience?.kind ?? "board",
    from: toLocalInput(n?.audience?.from),
    to: toLocalInput(n?.audience?.to),
    email: n?.send_email ?? false,
    templateId: n?.template_id ?? "",
    variables: { ...(n?.variables ?? {}) },
  };
}

const MAX_RANGE_MS = 31 * 86_400_000;
export function validRange(from: string, to: string): boolean {
  if (!from || !to) return false;
  const span = Date.parse(fromLocalInput(to)) - Date.parse(fromLocalInput(from));
  return span > 0 && span <= MAX_RANGE_MS;
}

export function audienceOf(d: Draft): NoticeAudience | null {
  if (d.audience === "board") return null;
  if (d.audience === "space_users") return { kind: "space_users" };
  return validRange(d.from, d.to)
    ? { kind: "reservation_range", from: fromLocalInput(d.from), to: fromLocalInput(d.to) }
    : null;
}

export type Errors = Record<string, Key>;
const outside = (text: string, max: number) => !text.trim() || text.trim().length > max;

/** `needed` son las variables que pide la plantilla elegida; `locked`, un aviso ya publicado. */
export function validateNotice(d: Draft, needed: string[], now: number, locked: boolean): Errors {
  const e: Errors = {};
  if (d.templateId && !locked) {
    for (const v of needed) if (outside(d.variables[v] ?? "", 200)) e[`variables.${v}`] = "comms.err.variable";
  } else {
    if (outside(d.title, 120)) e.title = "comms.err.title";
    if (outside(d.body, 2000)) e.body = "comms.err.body";
  }
  if (d.expires && Date.parse(fromLocalInput(d.expires)) <= now) e.expires = "comms.err.expires";
  if (!locked && d.audience === "reservation_range" && !validRange(d.from, d.to)) e.range = "comms.err.range";
  if (!locked && d.email && d.audience === "board") e.email = "comms.err.audience";
  return e;
}

/** Cuerpo de la escritura. Un aviso publicado conserva audiencia, correo y variables tal como están (409 si cambian). */
export function toNotice(d: Draft, status: Notice["status"], original: Notice | null): Notice {
  const content = {
    kind: d.kind,
    title: d.title.trim(),
    body: d.body.trim(),
    status,
    expires_at: d.expires ? fromLocalInput(d.expires) : null,
  };
  if (original && original.status !== "draft") {
    const { audience, send_email, template_id, variables } = original;
    return { ...content, audience, send_email, template_id, variables };
  }
  return {
    ...content,
    audience: audienceOf(d),
    send_email: d.email && d.audience !== "board",
    template_id: d.templateId || null,
    variables: d.templateId ? d.variables : null,
  };
}

const MARK = /\{\{\s*([^{}]*?)\s*\}\}/g;
/** Nombres usados entre llaves dobles en los textos de una plantilla, en orden y sin repetir. */
export const usedVariables = (...texts: string[]) => [
  ...new Set(texts.flatMap((x) => [...x.matchAll(MARK)].map((m) => m[1]!))),
];

export function validateTemplate(t: TemplateWrite): Errors {
  const e: Errors = {};
  if (outside(t.name, 80)) e.name = "comms.tpl.err.name";
  if (outside(t.title_template, 160)) e.title_template = "comms.tpl.err.title";
  if (outside(t.body_template, 2400)) e.body_template = "comms.tpl.err.body";
  const known: string[] = VARIABLES;
  if (usedVariables(t.title_template, t.body_template).some((v) => !known.includes(v)))
    e.body_template = "comms.tpl.err.unknown";
  return e;
}
