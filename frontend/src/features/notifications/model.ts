// Lógica pura de las notificaciones: origen de cada aviso (FE-36), agrupación por día, consentimiento vigente (FE-30),
// reglas de destinatarios con silencio y escalamiento por defecto de DLT-015 (FE-108) y lectura del presupuesto de correo (D-17).
import type { BadgeTone } from "../../components/ui/Badge";
import type { Key, Params } from "../../i18n";
import type {
  Channel,
  EmailBudget,
  Notification,
  NotificationConsent,
  NotificationSettings,
  RecipientRule,
  RuleSeverity,
  RuleStage,
  SourceKind,
  TargetRole,
} from "./api";

export interface Message {
  key: Key;
  params?: Params;
}
type Role = "user" | "operator" | "admin";

/** Versión del texto de consentimiento de correo que ve la persona (FE-94); cambia cuando cambia ese texto. */
export const CONSENT_NOTICE_VERSION = "notificaciones-correo-2026-11";

export const KIND = {
  alert: "notif.kind.alert",
  notice: "notif.kind.notice",
  reservation: "notif.kind.reservation",
  system: "notif.kind.system",
  closure: "notif.kind.closure",
  report: "notif.kind.report",
  bulletin: "notif.kind.bulletin",
  daily_ops: "notif.kind.dailyOps",
  reminder: "notif.kind.reminder",
  reservation_event: "notif.kind.reservationEvent",
  waitlist_offer: "notif.kind.waitlistOffer",
  reservation_released: "notif.kind.reservationReleased",
  series_conflict: "notif.kind.seriesConflict",
  event_registration: "notif.kind.eventRegistration",
  newsletter: "notif.kind.newsletter",
  send_approval: "notif.kind.sendApproval",
  survey: "notif.kind.survey",
  incident: "notif.kind.incident",
  work_item: "notif.kind.workItem",
} as const satisfies Record<SourceKind, Key>;

export const CHANNEL = {
  platform: "notif.channel.platform",
  email: "notif.channel.email",
} as const satisfies Record<Channel, Key>;

export const STAGE = {
  initial: "notif.stage.initial",
  escalation: "notif.stage.escalation",
} as const satisfies Record<RuleStage, Key>;

export const SEVERITY = {
  low: { key: "notif.severity.low", tone: "nodata", rank: 0 },
  medium: { key: "notif.severity.medium", tone: "warn", rank: 1 },
  high: { key: "notif.severity.high", tone: "critical", rank: 2 },
} as const satisfies Record<RuleSeverity, { key: Key; tone: BadgeTone; rank: number }>;

export const TARGET = {
  operator: "notif.target.operator",
  admin: "notif.target.admin",
} as const satisfies Record<TargetRole, Key>;

export interface Origin {
  path: string;
  label: Key;
}

/**
 * Enlace al objeto que originó el aviso, según el rol (FE-36). Solo se enlaza a vistas que la persona puede abrir;
 * sin origen conocido, el aviso se lee en la bandeja.
 */
export function originOf(n: Notification, role: Role, slugOf: (spaceId: string) => string | undefined): Origin | null {
  const slug = n.space_id ? slugOf(n.space_id) : undefined;
  const espacio = slug ? `space=${encodeURIComponent(slug)}` : "";
  const con = (base: string, extra = "") => {
    const consulta = [espacio, extra].filter(Boolean).join("&");
    return consulta ? `${base}?${consulta}` : base;
  };
  if (n.source_kind === "alert") {
    if (role === "user") return slug ? { path: con("/panel"), label: "notif.origin.panel" } : null;
    return {
      path: con("/ops/alerts", n.source_id ? `alert=${encodeURIComponent(n.source_id)}` : ""),
      label: "notif.origin.alert",
    };
  }
  if (n.source_kind === "reservation") return { path: con("/bookings", "tab=mine"), label: "notif.origin.reservation" };
  if (n.source_kind === "closure") return { path: con("/bookings"), label: "notif.origin.closure" };
  if (n.source_kind === "report") return { path: "/ops/stats", label: "notif.origin.report" };
  if (n.source_kind === "survey") return { path: con("/ops/surveys"), label: "notif.origin.survey" };
  if (n.source_kind === "send_approval" && role === "admin")
    return { path: "/admin/send-approvals", label: "notif.origin.approval" };
  return null;
}

export type DayGroup = { key: string; label: Message; items: Notification[] };

const DIA = new Intl.DateTimeFormat("es-PE", { weekday: "long", day: "numeric", month: "long" });
const claveDia = (d: Date) => `${d.getFullYear()}-${d.getMonth()}-${d.getDate()}`;

/** Agrupa por día local, del más reciente al más antiguo, con «Hoy» y «Ayer» (reconocimiento antes que recuerdo). */
export function groupByDay(items: readonly Notification[], now: number): DayGroup[] {
  const hoy = new Date(now);
  const ayer = new Date(now - 86_400_000);
  const grupos = new Map<string, DayGroup>();
  const ordenadas = [...items].sort((a, b) => Date.parse(b.created_at) - Date.parse(a.created_at));
  for (const n of ordenadas) {
    const d = new Date(n.created_at);
    const k = claveDia(d);
    if (!grupos.has(k)) {
      const label: Message =
        k === claveDia(hoy)
          ? { key: "notif.day.today" }
          : k === claveDia(ayer)
            ? { key: "notif.day.yesterday" }
            : { key: "notif.day.other", params: { date: DIA.format(d) } };
      grupos.set(k, { key: k, label, items: [] });
    }
    grupos.get(k)?.items.push(n);
  }
  return [...grupos.values()];
}

export const unreadCount = (items: readonly Notification[]) => items.filter((n) => !n.read_at).length;

/** Marca como leídas en memoria (respuesta inmediata); `ids` vacío marca todas las creadas hasta `before`. */
export function withRead(items: readonly Notification[], at: string, ids?: ReadonlySet<string>): Notification[] {
  return items.map((n) =>
    n.read_at || (ids ? !ids.has(n.notification_id) : Date.parse(n.created_at) > Date.parse(at))
      ? n
      : { ...n, read_at: at },
  );
}

/** Decisión vigente de correo: la más reciente; sin decisión, el correo no se usa (FE-30, DLT-015). */
export function emailConsent(s: NotificationSettings | undefined): NotificationConsent | null {
  const correo = (s?.consents ?? []).filter((c) => c.channel === "email");
  correo.sort((a, b) => Date.parse(b.decided_at) - Date.parse(a.decided_at));
  return correo[0] ?? null;
}

/** Canal que de verdad rige: el correo solo con consentimiento vigente; si no, la plataforma. */
export function effectiveChannel(s: NotificationSettings | undefined): Channel {
  return s?.preferred_channel === "email" && emailConsent(s)?.granted ? "email" : "platform";
}

export const DEFAULT_QUIET = { start: "22:00", end: "07:00" } as const;
export const DEFAULT_ESCALATION_MIN = 30;

/** Regla nueva con los valores por defecto de DLT-015: silencio de 22:00 a 07:00, plataforma y activa. */
export const newRule = (stage: RuleStage = "initial"): RecipientRule => ({
  stage,
  min_severity: stage === "escalation" ? "high" : "medium",
  target_role: stage === "escalation" ? "admin" : "operator",
  channel: "platform",
  quiet_enabled: true,
  quiet_start: DEFAULT_QUIET.start,
  quiet_end: DEFAULT_QUIET.end,
  enabled: true,
  target_user_id: null,
});

/** Cómo se describe el silencio de una regla; las alertas altas nunca se silencian (02 §5.5, DLT-015). */
export function quietOf(r: RecipientRule): Message {
  if (r.min_severity === "high") return { key: "notif.quiet.never" };
  if (r.quiet_enabled === false) return { key: "notif.quiet.off" };
  return {
    key: "notif.quiet.range",
    params: { start: r.quiet_start ?? DEFAULT_QUIET.start, end: r.quiet_end ?? DEFAULT_QUIET.end },
  };
}

export type RuleErrors = Partial<Record<"quiet" | "person", Message>>;
const HORA_RE = /^([01]\d|2[0-3]):[0-5]\d$/;

/** Valida antes de enviar (prevención de errores); el servidor vuelve a validar. */
export function validateRule(r: RecipientRule, byPerson: boolean): RuleErrors {
  const e: RuleErrors = {};
  if (r.quiet_enabled !== false && r.min_severity !== "high") {
    const ini = r.quiet_start ?? "";
    const fin = r.quiet_end ?? "";
    if (!HORA_RE.test(ini) || !HORA_RE.test(fin)) e.quiet = { key: "notif.rules.err.quietFormat" };
    else if (ini === fin) e.quiet = { key: "notif.rules.err.quietSame" };
  }
  if (byPerson && !r.target_user_id) e.person = { key: "notif.rules.err.person" };
  return e;
}

/** Orden estable de la tabla: aviso inicial antes que escalamiento, severidad de mayor a menor y rol. */
export function sortRules(rules: readonly RecipientRule[]): RecipientRule[] {
  const etapa = (s: RuleStage) => (s === "initial" ? 0 : 1);
  return [...rules].sort(
    (a, b) =>
      etapa(a.stage) - etapa(b.stage) ||
      SEVERITY[b.min_severity].rank - SEVERITY[a.min_severity].rank ||
      a.target_role.localeCompare(b.target_role),
  );
}

export interface BudgetView {
  pct: number;
  tone: BadgeTone;
  left: number;
  status: Message;
}

/** Consumo del día frente al tope; desde el 80 % avisa y al agotarse los correos esperan al día siguiente (CP-37). */
export function budgetView(b: EmailBudget): BudgetView {
  const pct = Math.min(100, Math.round((b.used / b.daily_limit) * 100));
  const left = Math.max(0, b.daily_limit - b.used);
  if (left === 0) return { pct, tone: "critical", left, status: { key: "notif.budget.exhausted" } };
  if (pct >= 80) return { pct, tone: "warn", left, status: { key: "notif.budget.near" } };
  return { pct, tone: "ok", left, status: { key: "notif.budget.ok" } };
}

export type EmailKind = NonNullable<NotificationSettings["email_kinds"]>[number]["kind"];

const EMAIL_KINDS: EmailKind[] = [
  "alert_critical",
  "alert",
  "reservation",
  "notice",
  "report",
  "daily_ops",
  "reminder",
];

/** Filas de correo por tipo (FE-202): lo que no venga del servidor está activado; el parte diario es del personal. */
export function emailKindRows(saved: NotificationSettings["email_kinds"], staff: boolean) {
  return EMAIL_KINDS.filter((kind) => staff || kind !== "daily_ops").map((kind) => {
    const s = saved?.find((k) => k.kind === kind);
    const configurable = kind !== "alert_critical" && (s?.configurable ?? true);
    return { kind, configurable, enabled: !configurable || (s?.enabled ?? true) };
  });
}
