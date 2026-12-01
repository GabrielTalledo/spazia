// Lógica pura del editor de reglas de alerta (FE-43, FE-44, FE-100, RF-12): borrador del formulario, plantillas, validación
// coherente con el contrato, cuerpo de la petición y traducción de los rechazos por campo. Sin React para probarla aislada.
import type { Key } from "../../i18n";
import type { AlertRule, AlertRuleBody, AlertSeverity } from "./api";
import { formatValue, LOCAL_ALARM, localAlarmOf, type Message, type VariableInfo } from "./model";

export type RuleSource = AlertRule["source"];
export type RuleOperator = AlertRule["operator"];
export type LocalAlarm = AlertRule["local_alarm"];

/** Campos del formulario; los textos llegan como cadenas para validar lo que la persona escribe. */
export interface RuleDraft {
  source: RuleSource;
  variable: string;
  operator: RuleOperator;
  low: string;
  high: string;
  hysteresis: string;
  holdMinutes: string;
  severity: AlertSeverity;
  escalation: string;
  enabled: boolean;
  localAlarm: LocalAlarm;
  /** Procedimiento de respuesta opcional (CAMBIO-019): un paso por línea y lo que pasa si no se atiende. */
  responseSteps: string;
  consequence: string;
}

export type RuleField =
  | "variable"
  | "low"
  | "high"
  | "hysteresis"
  | "holdMinutes"
  | "escalation"
  | "localAlarm"
  | "responseSteps"
  | "consequence";
export type RuleErrors = Partial<Record<RuleField, Message>>;

export const OPERATORS = ["above", "below", "outside"] as const satisfies readonly RuleOperator[];
export const OPERATOR_KEY = {
  above: "alerts.rules.op.above",
  below: "alerts.rules.op.below",
  outside: "alerts.rules.op.outside",
} as const satisfies Record<RuleOperator, Key>;
export const LOCAL_ALARMS = Object.keys(LOCAL_ALARM) as LocalAlarm[];

/** Rango de escalamiento del contrato (minutos). */
export const ESCALATION_MIN = 5;
export const ESCALATION_MAX = 120;
/** Longitudes máximas del procedimiento de respuesta según el contrato. */
export const RESPONSE_STEPS_MAX = 600;
export const CONSEQUENCE_MAX = 200;

export const needsLow = (op: RuleOperator) => op === "below" || op === "outside";
export const needsHigh = (op: RuleOperator) => op === "above" || op === "outside";

/** Número escrito con coma o punto; vacío es `null` y lo que no es número, `NaN`. */
export function parseNumber(texto: string): number | null {
  const limpio = texto.trim().replace(",", ".");
  if (!limpio) return null;
  return /^-?\d+(\.\d+)?$/.test(limpio) ? Number(limpio) : Number.NaN;
}

const numero = (v: number | null | undefined) => (v === null || v === undefined ? "" : String(v));
const minutos = (segundos: number) => String(Math.round((segundos / 60) * 100) / 100);

export function draftFromRule(r: AlertRule): RuleDraft {
  return {
    source: r.source,
    variable: r.variable ?? "",
    operator: r.operator,
    low: numero(r.threshold_low),
    high: numero(r.threshold_high),
    hysteresis: numero(r.hysteresis ?? 0),
    holdMinutes: minutos(r.hold_seconds),
    severity: r.severity,
    escalation: String(r.escalation_minutes ?? 30),
    enabled: r.enabled,
    localAlarm: localAlarmOf(r),
    responseSteps: r.response_steps ?? "",
    consequence: r.consequence ?? "",
  };
}

export const TEMPLATES = ["blank", "uvHigh", "heat", "nodeSilence"] as const;
export type TemplateId = (typeof TEMPLATES)[number];

/** Plantillas de partida (FE-43); la de IUV usa el umbral de la alerta por defecto del diseño (IUV ≥ 8, DIGESTO RF-12). */
const TEMPLATE_DRAFT: Record<TemplateId, Partial<RuleDraft> & { needs?: string }> = {
  blank: {},
  uvHigh: {
    variable: "uv_index",
    operator: "above",
    high: "8",
    hysteresis: "0.5",
    holdMinutes: "10",
    severity: "high",
    localAlarm: "display",
    needs: "uv_index",
  },
  heat: {
    variable: "temp_c",
    operator: "above",
    high: "32",
    hysteresis: "1",
    holdMinutes: "10",
    severity: "medium",
    needs: "temp_c",
  },
  nodeSilence: { source: "node_silence", variable: "", holdMinutes: "0", severity: "medium" },
};

export const TEMPLATE_KEY = {
  blank: "alerts.rules.template.blank",
  uvHigh: "alerts.rules.template.uvHigh",
  heat: "alerts.rules.template.heat",
  nodeSilence: "alerts.rules.template.nodeSilence",
} as const satisfies Record<TemplateId, Key>;

/** Plantillas que el espacio puede usar: las de una variable solo si el espacio la mide. */
export const templatesFor = (variables: readonly string[]) =>
  TEMPLATES.filter((id) => {
    const necesita = TEMPLATE_DRAFT[id].needs;
    return !necesita || variables.includes(necesita);
  });

export function newDraft(template: TemplateId, variables: readonly string[]): RuleDraft {
  const { needs: _needs, ...base } = TEMPLATE_DRAFT[template];
  return {
    source: "variable",
    variable: variables[0] ?? "",
    operator: "above",
    low: "",
    high: "",
    hysteresis: "0",
    holdMinutes: "5",
    severity: "medium",
    escalation: "30",
    enabled: true,
    localAlarm: "none",
    responseSteps: "",
    consequence: "",
    ...base,
  };
}

/** Valida como lo hará el núcleo, para avisar antes de enviar; el núcleo sigue siendo quien decide. */
export function validateDraft(d: RuleDraft, variables: readonly string[]): RuleErrors {
  const e: RuleErrors = {};
  if (d.source === "variable") {
    if (!d.variable || !variables.includes(d.variable)) e.variable = { key: "alerts.rules.err.variable" };
    const bajo = parseNumber(d.low);
    const alto = parseNumber(d.high);
    if (needsLow(d.operator)) {
      if (bajo === null)
        e.low = { key: d.operator === "outside" ? "alerts.rules.err.lowRequired" : "alerts.rules.err.limitRequired" };
      else if (Number.isNaN(bajo)) e.low = { key: "alerts.rules.err.number" };
    }
    if (needsHigh(d.operator)) {
      if (alto === null)
        e.high = { key: d.operator === "outside" ? "alerts.rules.err.highRequired" : "alerts.rules.err.limitRequired" };
      else if (Number.isNaN(alto)) e.high = { key: "alerts.rules.err.number" };
    }
    if (d.operator === "outside" && !e.low && !e.high && bajo !== null && alto !== null && bajo > alto)
      e.low = { key: "alerts.rules.err.order" };
    const margen = parseNumber(d.hysteresis);
    if (margen !== null && (Number.isNaN(margen) || margen < 0)) e.hysteresis = { key: "alerts.rules.err.hysteresis" };
  }
  const hold = parseNumber(d.holdMinutes);
  if (hold === null || Number.isNaN(hold) || hold < 0) e.holdMinutes = { key: "alerts.rules.err.hold" };
  const esc = parseNumber(d.escalation);
  if (esc === null || !Number.isInteger(esc) || esc < ESCALATION_MIN || esc > ESCALATION_MAX)
    e.escalation = { key: "alerts.rules.err.escalation", params: { min: ESCALATION_MIN, max: ESCALATION_MAX } };
  return e;
}

/** Cuerpo de la petición; sin el identificador (solo lectura) y con los umbrales que el operador no usa en `null`. */
export function toBody(d: RuleDraft): AlertRuleBody {
  const variable = d.source === "variable";
  const op: RuleOperator = variable ? d.operator : "above";
  return {
    source: d.source,
    variable: variable ? d.variable : null,
    operator: op,
    threshold_low: variable && needsLow(op) ? parseNumber(d.low) : null,
    threshold_high: variable && needsHigh(op) ? parseNumber(d.high) : null,
    hysteresis: variable ? (parseNumber(d.hysteresis) ?? 0) : 0,
    hold_seconds: Math.round((parseNumber(d.holdMinutes) ?? 0) * 60),
    severity: d.severity,
    escalation_minutes: parseNumber(d.escalation) ?? 30,
    enabled: d.enabled,
    local_alarm: d.localAlarm,
    response_steps: d.responseSteps.trim() || null,
    consequence: d.consequence.trim() || null,
  };
}

/** Campo del contrato (tal como lo nombra el problema del núcleo) a campo del formulario. */
const FIELD_OF: Record<string, [RuleField, Key]> = {
  variable: ["variable", "alerts.rules.err.variable"],
  threshold_low: ["low", "alerts.rules.err.serverLow"],
  threshold_high: ["high", "alerts.rules.err.serverHigh"],
  hysteresis: ["hysteresis", "alerts.rules.err.hysteresis"],
  hold_seconds: ["holdMinutes", "alerts.rules.err.hold"],
  escalation_minutes: ["escalation", "alerts.rules.err.escalation"],
  local_alarm: ["localAlarm", "alerts.rules.err.localAlarm"],
  response_steps: ["responseSteps", "alerts.rules.err.responseSteps"],
  consequence: ["consequence", "alerts.rules.err.consequence"],
};

/** Rechazo del núcleo por campo a textos del catálogo; nunca se muestra el texto crudo del servidor. */
export function serverErrors(errors: readonly { field: string }[] | undefined): RuleErrors {
  const e: RuleErrors = {};
  for (const { field } of errors ?? []) {
    const par = FIELD_OF[field];
    if (par && !e[par[0]]) e[par[0]] = { key: par[1], params: { min: ESCALATION_MIN, max: ESCALATION_MAX } };
  }
  return e;
}

export const hasErrors = (e: RuleErrors) => Object.keys(e).length > 0;

/** Mensaje general de un rechazo al guardar según el estado HTTP. */
export function saveProblem(status: number): Key {
  if (status === 400 || status === 422) return "alerts.rules.problem.invalid";
  if (status === 403) return "alerts.rules.problem.forbidden";
  if (status === 404) return "alerts.rules.problem.missing";
  if (status === 409 || status === 412) return "alerts.rules.problem.conflict";
  return "alerts.rules.problem.generic";
}

const CAUSE_KEY = {
  title: { above: "alerts.cause.above", below: "alerts.cause.below", outside: "alerts.cause.outside" },
  preview: {
    above: "alerts.rules.cause.above",
    below: "alerts.rules.cause.below",
    outside: "alerts.rules.cause.outside",
  },
} as const satisfies Record<string, Record<RuleOperator, Key>>;

/** Condición de la regla en palabras: título de la fila o frase de la vista previa; `null` si aún está incompleta. */
export function ruleCause(r: AlertRuleBody, info: VariableInfo | undefined, modo: "title" | "preview"): Message | null {
  if (r.source === "node_silence") return modo === "title" ? { key: "alerts.cause.nodeSilence" } : null;
  if (!info) return null;
  const bajo = formatValue(r.threshold_low, info);
  const alto = formatValue(r.threshold_high, info);
  const key = CAUSE_KEY[modo][r.operator];
  if (r.operator === "above" && alto) return { key, params: { variable: info.name, limit: alto } };
  if (r.operator === "below" && bajo) return { key, params: { variable: info.name, limit: bajo } };
  if (r.operator === "outside" && bajo && alto) return { key, params: { variable: info.name, low: bajo, high: alto } };
  return modo === "title" ? { key: "alerts.cause.variable", params: { variable: info.name } } : null;
}
