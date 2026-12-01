// Reglas puras de la vista «API y webhooks»: etiquetas de alcance y eventos, tonos de estado, validación de formularios
// (mismos límites que el contrato) y agregación del uso por hora. Sin estado ni red, para probarlas por separado.
import type { BadgeTone } from "../../components/ui/Badge";
import type { Key } from "../../i18n";
import { ProblemError, problemStatus } from "../identity/http";
import type { ApiClient, EventType, Scope, Webhook, WebhookDelivery } from "./api";

export const SCOPES: { scope: Scope; label: Key; short: Key; hint: Key }[] = [
  {
    scope: "space:read",
    label: "apiadm.scope.space",
    short: "apiadm.scope.spaceShort",
    hint: "apiadm.new.scopeSpaceHint",
  },
  {
    scope: "aggregates:read",
    label: "apiadm.scope.aggregates",
    short: "apiadm.scope.aggregatesShort",
    hint: "apiadm.new.scopeAggHint",
  },
];

export const EVENT_KEY: Record<EventType, Key> = {
  "alert.opened": "apiadm.event.alertOpened",
  "alert.closed": "apiadm.event.alertClosed",
  "report.ready": "apiadm.event.reportReady",
  "task_run.finished": "apiadm.event.taskFinished",
  "node.status_changed": "apiadm.event.nodeStatus",
  "webhook.ping": "apiadm.event.ping",
};

/** Eventos que el administrador puede suscribir; la comprobación de conexión se pide aparte. */
export const SELECTABLE_EVENTS: EventType[] = [
  "alert.opened",
  "alert.closed",
  "report.ready",
  "task_run.finished",
  "node.status_changed",
];

export const eventKey = (tipo: string): Key =>
  tipo in EVENT_KEY ? EVENT_KEY[tipo as EventType] : "apiadm.event.other";

export const HOOK_TONE: Record<Webhook["status"], BadgeTone> = { active: "ok", paused: "nodata", disabled: "critical" };
export const HOOK_KEY: Record<Webhook["status"], Key> = {
  active: "apiadm.hook.active",
  paused: "apiadm.hook.paused",
  disabled: "apiadm.hook.disabled",
};
export const DELIVERY_TONE: Record<WebhookDelivery["state"], BadgeTone> = {
  pending: "nodata",
  retrying: "warn",
  delivered: "ok",
  dead: "critical",
};
export const DELIVERY_KEY: Record<WebhookDelivery["state"], Key> = {
  pending: "apiadm.dl.pending",
  retrying: "apiadm.dl.retrying",
  delivered: "apiadm.dl.delivered",
  dead: "apiadm.dl.dead",
};

type Failure = NonNullable<WebhookDelivery["last_error"]>;
const FAIL_KEY: Record<Failure, Key> = {
  timeout: "apiadm.fail.late", // permitido-termino: valor del contrato, no se muestra
  connection: "apiadm.fail.connection",
  http_status: "apiadm.fail.statusPlain",
  blocked_destination: "apiadm.fail.blocked",
  redirect: "apiadm.fail.redirect",
  tls: "apiadm.fail.tls",
};

/** Clave y parámetros del último resultado; `null` si aún no hubo intento. */
export function lastResult(d: WebhookDelivery): { key: Key; code?: number } | null {
  if (d.last_error === "http_status" && d.last_status) return { key: "apiadm.fail.status", code: d.last_status };
  if (d.last_error) return { key: FAIL_KEY[d.last_error] };
  if (d.last_status) return { key: "apiadm.dl.status", code: d.last_status };
  return null;
}

/** Duración del último intento en milisegundos; `null` si todavía no hubo ninguno. */
export const lastDuration = (d: WebhookDelivery): number | null => d.last_duration_ms ?? null;

export const canResend = (d: WebhookDelivery) => d.state === "delivered" || d.state === "dead";
export const inFlight = (d: WebhookDelivery) => d.state === "pending" || d.state === "retrying";

/** Nombre corto del destino para listas y anuncios; si la dirección no se puede leer, se muestra tal cual. */
export function hostOf(url: string): string {
  try {
    return new URL(url).host;
  } catch {
    return url;
  }
}

export const MAX_QUOTA = 600;
export const DEFAULT_QUOTA = 60;

export interface ClientDraft {
  name: string;
  spaces: string[];
  scopes: Scope[];
  quota: string;
}
export type ClientErrors = Partial<Record<"name" | "spaces" | "scopes" | "quota", Key>>;

export function validateClient(d: ClientDraft): ClientErrors {
  const e: ClientErrors = {};
  const nombre = d.name.trim();
  if (nombre.length < 1 || nombre.length > 80) e.name = "apiadm.new.nameError";
  if (d.spaces.length < 1 || d.spaces.length > 50) e.spaces = "apiadm.new.spacesError";
  if (d.scopes.length < 1) e.scopes = "apiadm.new.scopesError";
  const cuota = Number(d.quota);
  if (!/^\d+$/.test(d.quota.trim()) || cuota < 1 || cuota > MAX_QUOTA) e.quota = "apiadm.new.quotaError";
  return e;
}

export const clientBody = (d: ClientDraft): ApiClient => ({
  name: d.name.trim(),
  space_ids: d.spaces,
  scopes: d.scopes,
  quota_per_minute: Number(d.quota),
});

/** Primer filtro en el navegador (https, puerto 443, longitud); la validación de direcciones la hace el servidor. */
export function isAllowedUrl(url: string): boolean {
  const texto = url.trim();
  if (!texto || texto.length > 2048) return false;
  try {
    const u = new URL(texto);
    return u.protocol === "https:" && (u.port === "" || u.port === "443") && u.hostname.length > 0 && !u.username;
  } catch {
    return false;
  }
}

export interface HookDraft {
  url: string;
  description: string;
  events: EventType[];
}
export type HookErrors = Partial<Record<"url" | "description" | "events", Key>>;

export function validateHook(d: HookDraft): HookErrors {
  const e: HookErrors = {};
  if (!isAllowedUrl(d.url)) e.url = "apiadm.form.urlError";
  if (d.description.trim().length > 200) e.description = "apiadm.form.descriptionError";
  if (d.events.length < 1 || d.events.length > 6) e.events = "apiadm.form.eventsError";
  return e;
}

export const hookBody = (d: HookDraft, status: Webhook["status"]): Webhook => ({
  url: d.url.trim(),
  event_types: d.events,
  status,
  ...(d.description.trim() ? { description: d.description.trim() } : {}),
});

/** Errores del servidor que caen en un campo del formulario (400 con `errors[]`, 409 por duplicado). */
export function hookServerError(e: unknown): HookErrors | null {
  if (e instanceof ProblemError && e.status === 400 && e.problem.errors?.some((x) => x.field === "url"))
    return {
      url: e.problem.errors.some((x) => x.code === "destination_not_allowed")
        ? "apiadm.form.urlBlocked"
        : "apiadm.form.urlError",
    };
  if (problemStatus(e) === 409) return { url: "apiadm.form.urlDuplicate" };
  return null;
}

export function clientServerError(e: unknown): ClientErrors | Key | null {
  if (problemStatus(e) === 409) return { name: "apiadm.new.duplicate" };
  if (e instanceof ProblemError && e.status === 400) {
    const campos = e.problem.errors?.map((x) => x.field) ?? [];
    if (campos.includes("name")) return { name: "apiadm.new.nameError" };
    if (campos.includes("quota_per_minute")) return { quota: "apiadm.new.quotaError" };
    return "apiadm.new.badSpace";
  }
  return null;
}

/** Texto de error de una acción por estado de la respuesta; el texto del servidor nunca se muestra. */
export function actionError(e: unknown, conflict: Key = "apiadm.err.conflict"): Key {
  const estado = problemStatus(e);
  if (estado === 403) return "apiadm.err.denied";
  if (estado === 404) return "apiadm.err.gone";
  if (estado === 409) return conflict;
  if (estado === 429) return "apiadm.err.busy";
  return "apiadm.err.save";
}

export interface HourBucket {
  hour: Date;
  requests: number;
  throttled: number;
}

/** 24 horas consecutivas que terminan en la hora de `now`; una hora sin fila no tuvo peticiones. */
export function hourlySeries(
  buckets: { hour: string; requests: number; throttled: number }[],
  now: Date,
): HourBucket[] {
  const fin = Math.floor(now.getTime() / 3_600_000) * 3_600_000;
  const porHora = new Map<number, { requests: number; throttled: number }>();
  for (const b of buckets) {
    const h = Math.floor(new Date(b.hour).getTime() / 3_600_000) * 3_600_000;
    const previo = porHora.get(h) ?? { requests: 0, throttled: 0 };
    porHora.set(h, { requests: previo.requests + b.requests, throttled: previo.throttled + b.throttled });
  }
  return Array.from({ length: 24 }, (_, i) => {
    const h = fin - (23 - i) * 3_600_000;
    const v = porHora.get(h) ?? { requests: 0, throttled: 0 };
    return { hour: new Date(h), ...v };
  });
}

export const sortClients = (lista: ApiClient[]) =>
  [...lista].sort(
    (a, b) => Number(a.status === "revoked") - Number(b.status === "revoked") || a.name.localeCompare(b.name, "es"),
  );
