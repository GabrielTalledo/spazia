// Borrador, validación y rótulos de las plantillas de espacio (FE-81, SPEC-030 R5-R7): mismos límites que
// `SpaceTemplateProfile`; el servidor sigue siendo la autoridad (422 si el perfil no cumple).
import { ApiError, ProblemError } from "../../api/http";
import type { Key } from "../../i18n";
import { DAYS, DEFAULT_HOURS, formatIntervals, parseIntervals, readHours, type Day, type OpeningHours } from "./hours";
import type { AlertRule, SpaceTemplate, TemplateKind, TemplateProfile } from "./TemplateApi";

export interface Msg {
  key: Key;
  params?: Record<string, string | number>;
}

export const KIND_KEY: Record<TemplateKind, Key> = {
  slab_or_court: "templates.kind.slab",
  park: "templates.kind.park",
  green_area_tables: "templates.kind.greenArea",
  esplanade: "templates.kind.esplanade",
  event_space: "templates.kind.event",
};
export const TEMPLATE_KINDS = Object.keys(KIND_KEY) as TemplateKind[];

export type SpaceKind = TemplateProfile["space_kind"];
export const SPACE_KINDS: SpaceKind[] = ["court", "slab", "park", "pool", "other"];

/** Variables del catálogo que una plantilla puede activar, con su rótulo (sin mostrar el código). */
export const VARIABLES: { code: string; key: Key }[] = [
  { code: "temperature", key: "templates.var.temperature" },
  { code: "relative_humidity", key: "templates.var.humidity" },
  { code: "uv_index", key: "templates.var.uv" },
  { code: "occupancy", key: "templates.var.occupancy" },
];
export const variableKey = (code: string): Key => VARIABLES.find((v) => v.code === code)?.key ?? "templates.var.other";

/** Campos numéricos de la política de reservas con su rótulo y sus límites (los mismos del servidor). */
export const POLICY_FIELDS = [
  { field: "slot_minutes", key: "templates.policy.slot", min: 1, max: 1440 },
  { field: "min_minutes", key: "templates.policy.min", min: 1, max: 32767 },
  { field: "max_minutes", key: "templates.policy.max", min: 1, max: 32767 },
  { field: "max_advance_days", key: "templates.policy.advance", min: 0, max: 366 },
  { field: "max_active_per_user", key: "templates.policy.active", min: 1, max: 1000 },
  { field: "max_per_day_per_user", key: "templates.policy.daily", min: 1, max: 1000 },
  { field: "cancel_deadline_minutes", key: "templates.policy.cancel", min: 0, max: 32767 },
  { field: "no_show_release_minutes", key: "templates.policy.release", min: 0, max: 32767 },
  { field: "waitlist_offer_minutes", key: "templates.policy.offer", min: 5, max: 1440 },
] as const satisfies readonly { field: string; key: Key; min: number; max: number }[];
export type PolicyField = (typeof POLICY_FIELDS)[number]["field"];

export interface RuleDraft {
  variable: string;
  operator: AlertRule["operator"];
  threshold: string;
  duration: string;
  severity: AlertRule["severity"];
}

export interface TemplateDraft {
  name: string;
  description: string;
  kind: TemplateKind;
  spaceKind: SpaceKind;
  capacity: string;
  timezone: string;
  hours: Record<Day, string>;
  variables: string[];
  rules: RuleDraft[];
  reservable: boolean;
  policy: Record<PolicyField, string>;
  waitlist: boolean;
  checkIn: boolean;
}

const DEFAULT_POLICY: Record<PolicyField, number> = {
  slot_minutes: 60,
  min_minutes: 60,
  max_minutes: 120,
  max_advance_days: 14,
  max_active_per_user: 2,
  max_per_day_per_user: 1,
  cancel_deadline_minutes: 120,
  no_show_release_minutes: 15,
  waitlist_offer_minutes: 30,
};

export const newRule = (variable = "temperature"): RuleDraft => ({
  variable,
  operator: "gt",
  threshold: "",
  duration: "30",
  severity: "medium",
});

/** Borrador desde una plantilla (edición o duplicado) o con los valores de una plantilla nueva. */
export function draftOf(tpl?: SpaceTemplate, copyName?: string): TemplateDraft {
  const p = tpl?.profile;
  const hours: OpeningHours = p ? readHours(p.opening_hours) : DEFAULT_HOURS;
  const policy = { ...DEFAULT_POLICY, ...(p?.booking_policy ?? {}) } as Record<string, unknown>;
  return {
    name: copyName ?? tpl?.name ?? "",
    description: tpl?.description ?? "",
    kind: tpl?.template_kind ?? "park",
    spaceKind: p?.space_kind ?? "park",
    capacity: p ? String(p.capacity) : "",
    timezone: p?.timezone ?? "America/Lima",
    hours: Object.fromEntries(DAYS.map((d) => [d, formatIntervals(hours[d])])) as Record<Day, string>,
    variables: p ? [...p.variables] : VARIABLES.map((v) => v.code),
    rules: (p?.alert_rules ?? []).map((r) => ({
      variable: r.variable,
      operator: r.operator,
      threshold: String(r.threshold),
      duration: String(r.duration_minutes),
      severity: r.severity,
    })),
    reservable: p?.reservable ?? false,
    policy: Object.fromEntries(POLICY_FIELDS.map(({ field }) => [field, String(policy[field] ?? "")])) as Record<
      PolicyField,
      string
    >,
    waitlist: Boolean(policy.waitlist_enabled ?? false),
    checkIn: Boolean(policy.check_in_required ?? false),
  };
}

export type Errors = Partial<Record<string, Msg>>;
const isInt = (s: string) => /^\d+$/.test(s.trim());

function validateRules(d: TemplateDraft, e: Errors) {
  d.rules.forEach((r, i) => {
    if (!d.variables.includes(r.variable)) e[`rule-${i}-variable`] = { key: "templates.err.ruleVariable" };
    if (r.threshold.trim() === "" || !Number.isFinite(Number(r.threshold.replace(",", "."))))
      e[`rule-${i}-threshold`] = { key: "templates.err.threshold" };
    const n = Number(r.duration);
    if (!isInt(r.duration) || n < 1 || n > 240) e[`rule-${i}-duration`] = { key: "templates.err.duration" };
  });
}

/** Valida el borrador campo a campo; sin errores devuelve el cuerpo exacto del contrato. */
export function validate(d: TemplateDraft): { errors: Errors; body?: SpaceTemplate } {
  const e: Errors = {};
  const name = d.name.trim();
  if (!name || name.length > 80) e.name = { key: "templates.err.name" };
  if (d.description.length > 500) e.description = { key: "templates.err.about" };
  const capacity = Number(d.capacity);
  if (!isInt(d.capacity) || capacity < 1 || capacity > 5000) e.capacity = { key: "templates.err.capacity" };
  if (!/^[A-Za-z_]+(\/[A-Za-z0-9_+-]+)+$|^UTC$/.test(d.timezone.trim())) e.timezone = { key: "templates.err.timezone" };
  const hours: OpeningHours = {};
  for (const day of DAYS) {
    const r = parseIntervals(d.hours[day]);
    if (r.problem) e[`h-${day}`] = { key: "templates.err.hours" };
    else hours[day] = r.tramos;
  }
  if (d.variables.length < 1 || d.variables.length > 12) e.variables = { key: "templates.err.variables" };
  validateRules(d, e);
  const policy: Record<string, number | boolean> = { waitlist_enabled: d.waitlist, check_in_required: d.checkIn };
  for (const { field, min, max } of POLICY_FIELDS) {
    const n = Number(d.policy[field]);
    if (!isInt(d.policy[field]) || n < min || n > max) e[field] = { key: "templates.err.range", params: { min, max } };
    else policy[field] = n;
  }
  if (Object.keys(e).length) return { errors: e };
  return {
    errors: {},
    body: {
      name,
      template_kind: d.kind,
      description: d.description.trim() || undefined,
      status: "active",
      profile: {
        space_kind: d.spaceKind,
        capacity,
        timezone: d.timezone.trim(),
        opening_hours: hours as TemplateProfile["opening_hours"],
        reservable: d.reservable,
        variables: d.variables,
        alert_rules: d.rules.map((r) => ({
          variable: r.variable,
          operator: r.operator,
          threshold: Number(r.threshold.replace(",", ".")),
          duration_minutes: Number(r.duration),
          severity: r.severity,
        })),
        booking_policy: policy as unknown as TemplateProfile["booking_policy"],
      },
    },
  };
}

/** Mensaje del rechazo del servidor al guardar o cambiar de estado una plantilla. */
export function saveError(e: unknown, action: "save" | "status" = "save"): Key {
  const code = e instanceof ProblemError ? e.problem.code : undefined;
  const status = e instanceof ApiError ? e.status : 0;
  if (code === "template_name_taken") return "templates.err.taken";
  if (code === "template_archived") return "templates.err.archived";
  if (status === 409) return action === "save" ? "templates.err.taken" : "templates.err.action";
  if (status === 422 || status === 400) return "templates.err.invalid";
  return action === "save" ? "templates.err.server" : "templates.err.action";
}
