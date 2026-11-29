// Modelo puro del panel de IA (FE-116): rango de fechas en hora de Lima, cifras legibles, rótulos del catálogo y motivo de
// bloqueo traducido. Sin red ni React, para probarlo aislado. El servidor no entrega texto de usuarios ni del modelo.
import { registerMessages, t } from "../../i18n";
import type { AiBlock, AiCall, AiUsageBucket, BlockLayer, CallFeature, CallStatus, SwitchKey } from "./api";
import { aiAdminMessages } from "./messages";

registerMessages(aiAdminMessages);

type AiKey = keyof typeof aiAdminMessages;
export const RANGE_DAYS = [7, 14, 30] as const;
export const GROUPS = ["day", "space", "role", "feature"] as const;
export const LAYERS: readonly BlockLayer[] = ["prefilter", "intent", "authorization", "output"];
export const FEATURES: readonly CallFeature[] = ["assistant", "report_summary", "daily_ops"];
export const STATUSES: readonly CallStatus[] = ["reserved", "answered", "refused", "failed", "released"];

const LIMA_DAY = new Intl.DateTimeFormat("en-CA", { timeZone: "America/Lima" });
/** Día `AAAA-MM-DD` en Lima. */
export const limaDay = (d: Date) => LIMA_DAY.format(d);

/** Últimos `days` días incluido hoy: fechas para el resumen y instantes para las listas. */
export function rangeOf(days: number, now = new Date()) {
  const start = new Date(now.getTime() - (days - 1) * 86_400_000);
  const from = limaDay(start);
  const to = limaDay(now);
  return { from, to, fromAt: `${from}T00:00:00-05:00`, toAt: new Date(now.getTime() + 60_000).toISOString() };
}

const nf = (max: number) => new Intl.NumberFormat("es-PE", { maximumFractionDigits: max });
export const int = (n: number | null | undefined) => (n === null || n === undefined ? null : nf(0).format(n));
const usd = new Intl.NumberFormat("es-PE", { style: "currency", currency: "USD", maximumFractionDigits: 4 });
export const money = (n: number | null | undefined) => (n === null || n === undefined ? null : usd.format(n));
export const percent = (r: number | null | undefined) =>
  r === null || r === undefined ? null : `${nf(1).format(r * 100)} %`;
export const millis = (n: number | null | undefined) =>
  n === null || n === undefined ? null : t("aiAdmin.ms", { n: nf(0).format(n) });

export const tokensOf = (b: Pick<AiUsageBucket, "input_tokens" | "output_tokens">) => b.input_tokens + b.output_tokens;
export const blocksOf = (b: Pick<AiUsageBucket, "blocks_by_layer">) =>
  Object.values(b.blocks_by_layer).reduce((a, n) => a + n, 0);

export const FEATURE_LABEL: Record<CallFeature, AiKey> = {
  assistant: "aiAdmin.featureAssistant",
  report_summary: "aiAdmin.featureReportSummary",
  daily_ops: "aiAdmin.featureDailyOps",
};
export const STATUS_LABEL: Record<CallStatus, { key: AiKey; tone: "ok" | "warn" | "critical" | "nodata" | "accent" }> =
  {
    reserved: { key: "aiAdmin.status.reserved", tone: "accent" },
    answered: { key: "aiAdmin.status.answered", tone: "ok" },
    refused: { key: "aiAdmin.status.refused", tone: "warn" },
    failed: { key: "aiAdmin.status.failed", tone: "critical" },
    released: { key: "aiAdmin.status.released", tone: "nodata" },
  };
export const ROLE_LABEL: Record<"user" | "operator" | "admin", AiKey> = {
  user: "aiAdmin.role.user",
  operator: "aiAdmin.role.operator",
  admin: "aiAdmin.role.admin",
};
export const roleText = (role: AiCall["role"]) => t(role ? ROLE_LABEL[role] : "aiAdmin.role.none");

export const SWITCH_LABEL: Record<SwitchKey, AiKey | null> = {
  ai: "aiAdmin.switchAll",
  ai_assistant: "aiAdmin.switchAssistant",
  ai_report_summary: "aiAdmin.switchReportSummary",
  ai_daily_ops: "aiAdmin.switchDailyOps",
  email: null,
  public_api: null,
  webhooks: null,
  instant_view: null,
  telegram: null,
  sensorthings_facade: null,
};

/** Motivos que registra el servidor (SPEC-019); la capa matiza «fuera de alcance». */
const KNOWN: Record<string, AiKey> = {
  injection_pattern: "aiAdmin.reason.injection",
  personal_data_or_markup: "aiAdmin.reason.sensitive",
  unverified_figure: "aiAdmin.reason.figure",
  unauthorized: "aiAdmin.reason.permission",
  out_of_scope: "aiAdmin.reason.scope",
  unsafe: "aiAdmin.reason.unsafe",
};
/** Variantes no previstas: se reconocen por familia. */
const FAMILIES: [RegExp, AiKey][] = [
  [/inject|jailbreak|instruction|prompt/i, "aiAdmin.reason.injection"],
  [/pii|personal|secret|sensitive|email|phone|document/i, "aiAdmin.reason.sensitive"],
  [/figure|number|unverified|digit/i, "aiAdmin.reason.figure"],
  [/space|role|permission|forbidden|auth|denied/i, "aiAdmin.reason.permission"],
  [/scope|topic|intent/i, "aiAdmin.reason.scope"],
];
function reasonKey(code: string, layer?: BlockLayer): AiKey {
  // En la capa de permisos, «fuera de alcance» significa un espacio o dato que el rol no puede ver.
  if (layer === "authorization" && code === "out_of_scope") return "aiAdmin.reason.permission";
  if (Object.hasOwn(KNOWN, code)) return KNOWN[code]!;
  return FAMILIES.find(([pattern]) => pattern.test(code))?.[1] ?? "aiAdmin.reason.other";
}
/** El código del motivo es interno: se traduce a una frase o a «Otro motivo», nunca se muestra tal cual. */
export const reasonText = (b: Pick<AiBlock, "reason_code"> & { layer?: BlockLayer }) =>
  t(reasonKey(b.reason_code, b.layer));

/** Hora de la llamada en Lima, corta. */
const WHEN = new Intl.DateTimeFormat("es-PE", { dateStyle: "short", timeStyle: "short", timeZone: "America/Lima" });
export const when = (iso: string) => WHEN.format(new Date(iso));

/** Rótulo de un grupo del resumen: la fecha se escribe corta y el resto viene legible del servidor. */
export const groupLabel = (by: (typeof GROUPS)[number], key: string, label: string) =>
  by === "day" && /^\d{4}-\d{2}-\d{2}$/.test(key)
    ? new Intl.DateTimeFormat("es-PE", { day: "2-digit", month: "short", timeZone: "UTC" }).format(
        new Date(`${key}T00:00:00Z`),
      )
    : label;

export interface SettingsDraft {
  user: string;
  operator: string;
  admin: string;
  monthly: string;
  perQuestion: string;
  spaceCap: string;
  alert: string;
}
export const draftOf = (s: {
  daily_questions: { user: number; operator: number; admin: number };
  monthly_budget_usd: number;
  max_cost_per_question_usd: number;
  space_monthly_cap_usd?: number;
  alert_threshold_pct?: number;
}): SettingsDraft => ({
  user: String(s.daily_questions.user),
  operator: String(s.daily_questions.operator),
  admin: String(s.daily_questions.admin),
  monthly: String(s.monthly_budget_usd),
  perQuestion: String(s.max_cost_per_question_usd),
  spaceCap: s.space_monthly_cap_usd === undefined ? "" : String(s.space_monthly_cap_usd),
  alert: s.alert_threshold_pct === undefined ? "" : String(s.alert_threshold_pct),
});

const parse = (v: string) => (v.trim() === "" ? null : Number(v.replace(",", ".")));
/** Convierte el borrador en el cuerpo del contrato, o `null` si algún valor no es válido (usuario entre 3 y 10, topes ≥ 0, aviso 1 a 100). */
export function toSettings<T extends { daily_questions: object }>(base: T, d: SettingsDraft) {
  const n = {
    user: parse(d.user),
    operator: parse(d.operator),
    admin: parse(d.admin),
    monthly: parse(d.monthly),
    per: parse(d.perQuestion),
    cap: parse(d.spaceCap),
    alert: parse(d.alert),
  };
  if ([n.user, n.operator, n.admin, n.monthly, n.per, n.cap, n.alert].some((v) => v !== null && !Number.isFinite(v)))
    return null;
  const ints = [n.user, n.operator, n.admin];
  if (ints.some((v) => v === null || !Number.isInteger(v) || v < 0)) return null;
  if ((n.user as number) < 3 || (n.user as number) > 10) return null;
  if (n.monthly === null || n.monthly < 0 || n.per === null || n.per < 0) return null;
  if (n.cap !== null && n.cap < 0) return null;
  if (n.alert !== null && (n.alert < 1 || n.alert > 100)) return null;
  return {
    ...base,
    daily_questions: { user: n.user as number, operator: n.operator as number, admin: n.admin as number },
    monthly_budget_usd: n.monthly,
    max_cost_per_question_usd: n.per,
    ...(n.cap === null ? {} : { space_monthly_cap_usd: n.cap }),
    ...(n.alert === null ? {} : { alert_threshold_pct: n.alert }),
  };
}
