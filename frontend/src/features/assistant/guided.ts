// Formulario puro de una consulta guiada (SPEC-019 R9): valores iniciales, validación y cuerpo de la ejecución. Las
// fechas se eligen por día del espacio (Lima, sin horario de verano) y el rango incluye ambos extremos.
import type { MessageKey } from "../../i18n";
import { ProblemError } from "../../api/http";
import type { GuidedParam, GuidedQuery, GuidedRun } from "./api";

export interface GuidedValues {
  date: string;
  from: string;
  to: string;
  duration: string;
  variable: string;
}

const DAY_MS = 86_400_000;
const limaDay = (ms: number) => new Date(ms - 5 * 3_600_000).toISOString().slice(0, 10);

export const initialValues = (now: number): GuidedValues => ({
  date: limaDay(now),
  from: limaDay(now - 6 * DAY_MS),
  to: limaDay(now),
  duration: "60",
  variable: "",
});

type Errors = Partial<Record<keyof GuidedValues, MessageKey>>;

const FIELD: Record<Exclude<GuidedParam, "space_id">, keyof GuidedValues> = {
  date: "date",
  from: "from",
  to: "to",
  duration_min: "duration",
  variable: "variable",
};

const fields = (query: GuidedQuery) =>
  query.params.flatMap((p) => (p.name === "space_id" ? [] : [{ field: FIELD[p.name], required: p.required }]));

export const fieldsOf = (query: GuidedQuery) => fields(query);

export function validate(query: GuidedQuery, values: GuidedValues): Errors {
  const errors: Errors = {};
  for (const { field, required } of fields(query))
    if (required && !values[field]) errors[field] = "assistant.guided.required";
  const names = new Set(fields(query).map((f) => f.field));
  if (names.has("from") && names.has("to") && values.from && values.to && values.to < values.from)
    errors.to = "assistant.guided.rangeOrder";
  const minutes = Number(values.duration);
  if (names.has("duration") && values.duration && !(Number.isInteger(minutes) && minutes >= 30 && minutes <= 240))
    errors.duration = "assistant.guided.durationRange";
  return errors;
}

export function toRun(query: GuidedQuery, values: GuidedValues, spaceId: string): GuidedRun {
  const run: GuidedRun = { space_id: spaceId };
  for (const { field } of fields(query)) {
    const value = values[field];
    if (!value) continue;
    if (field === "date") run.date = value;
    if (field === "from") run.from = `${value}T00:00:00-05:00`;
    if (field === "to") run.to = `${value}T23:59:59-05:00`;
    if (field === "duration") run.duration_min = Number(value);
    if (field === "variable") run.variable = value;
  }
  return run;
}

export function guidedProblem(error: unknown): MessageKey {
  if (!(error instanceof ProblemError)) return "assistant.guided.failed";
  if (error.status === 429) return "assistant.guided.rate";
  if (error.status === 403) return "assistant.guided.forbidden";
  if (error.status === 404) return "assistant.guided.missing";
  if (error.status === 400) return "assistant.guided.invalid";
  return "assistant.guided.failed";
}
