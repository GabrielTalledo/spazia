// Reglas puras de las encuestas: borrador, validación (1 a 5 preguntas), orden y respuestas completas (FE-38).
import type { components } from "../../api/schema";
import type { Key } from "../../i18n";
import { fromLocalInput, toLocalInput, type Errors } from "../comms/model";

type Schemas = components["schemas"];
export type Survey = Schemas["Survey"];
export type SurveyPatch = Schemas["SurveyPatch"];
export type SurveyResults = Schemas["SurveyResults"];
export type SurveyResponseSubmit = Schemas["SurveyResponseSubmit"];
export type SurveyQuestion = Schemas["SurveyQuestion"];
export type QuestionKind = SurveyQuestion["kind"];

export const MAX_QUESTIONS = 5;
export const MIN_OPTIONS = 2;
export const MAX_OPTIONS = 6;
export const SCALE = [1, 2, 3, 4, 5] as const;
/** Por debajo de este número de respuestas el servidor suprime el detalle. */
export const MIN_RESPONSES = 5;
export const SURVEY_TONE = { draft: "outline", open: "ok", closed: "nodata" } as const;

/** `uid` solo identifica la tarjeta en pantalla mientras se edita; no viaja. */
export interface QuestionDraft {
  uid: number;
  kind: QuestionKind;
  prompt: string;
  options: string[];
}

export interface SurveyDraft {
  title: string;
  closes: string;
  questions: QuestionDraft[];
}

export const blankQuestion = (uid: number): QuestionDraft => ({
  uid,
  kind: "single_choice",
  prompt: "",
  options: ["", ""],
});

export function surveyDraft(s: Survey | null): SurveyDraft {
  return {
    title: s?.title ?? "",
    closes: toLocalInput(s?.closes_at),
    questions: s
      ? s.questions.map((q, uid) => ({
          uid,
          kind: q.kind,
          prompt: q.prompt,
          options: q.options?.length ? [...q.options] : ["", ""],
        }))
      : [blankQuestion(0)],
  };
}

export function move<T>(items: readonly T[], index: number, step: -1 | 1): T[] {
  const next = [...items];
  const target = index + step;
  if (target < 0 || target >= next.length) return next;
  [next[index], next[target]] = [next[target]!, next[index]!];
  return next;
}

const outside = (text: string, max: number) => !text.trim() || text.trim().length > max;

/** Errores por clave: `title`, `closes`, `q{uid}` (texto) y `o{uid}` (opciones). */
export function validateSurvey(d: SurveyDraft, now: number): Errors {
  const e: Errors = {};
  if (outside(d.title, 120)) e.title = "survey.err.title";
  if (d.closes && Date.parse(fromLocalInput(d.closes)) <= now) e.closes = "survey.err.closes";
  for (const q of d.questions) {
    if (outside(q.prompt, 200)) e[`q${q.uid}`] = "survey.err.prompt";
    const count = q.options.length;
    if (q.kind === "single_choice" && (count < MIN_OPTIONS || count > MAX_OPTIONS || q.options.some((o) => !o.trim())))
      e[`o${q.uid}`] = "survey.err.options";
  }
  return e;
}

export function surveyBody(d: SurveyDraft) {
  return {
    title: d.title.trim(),
    closes_at: d.closes ? fromLocalInput(d.closes) : null,
    questions: d.questions.map((q) =>
      q.kind === "scale"
        ? { kind: q.kind, prompt: q.prompt.trim() }
        : { kind: q.kind, prompt: q.prompt.trim(), options: q.options.map((o) => o.trim()) },
    ),
  };
}

/** Respuestas elegidas por pregunta: índice de la opción o valor de la escala. */
export type Answers = Record<string, number>;

export const missingAnswers = (s: Survey, answers: Answers) =>
  s.questions.map((q) => q.question_id ?? "").filter((id) => answers[id] === undefined);

export function responseBody(s: Survey, answers: Answers): SurveyResponseSubmit {
  return {
    answers: s.questions.map((q) => {
      const question_id = q.question_id ?? "";
      const value = answers[question_id]!;
      return q.kind === "scale" ? { question_id, scale_value: value } : { question_id, option_index: value };
    }),
  };
}

/** Barras de una pregunta con cifra y porcentaje; la más elegida se resalta. */
export function bars(
  question: SurveyQuestion,
  counts: readonly number[],
  display: (count: number, percent: number) => string,
) {
  const labels = question.kind === "scale" ? SCALE.map(String) : (question.options ?? []);
  const total = counts.reduce((a, b) => a + b, 0);
  const top = Math.max(0, ...counts);
  return labels.map((label, i) => {
    const count = counts[i] ?? 0;
    return {
      key: String(i),
      label,
      value: count,
      display: display(count, total ? Math.round((count / total) * 100) : 0),
      highlight: top > 0 && count === top,
    };
  });
}

export const questionsText = (count: number): [Key, { count: number }] => [
  count === 1 ? "survey.open.questionsOne" : "survey.open.questions",
  { count },
];

/** La que conviene mostrar primero: una con resultados (abierta o cerrada) antes que un borrador. */
export const preferred = (surveys: readonly Survey[]) =>
  (surveys.find((s) => (s.status ?? "draft") !== "draft") ?? surveys[0])?.survey_id;

export type Headline = { mean: number } | { option: string; percent: number };

/** Lo más destacado de una pregunta: el promedio de una escala o la opción más elegida; `null` sin detalle. */
export function headline(
  question: SurveyQuestion,
  result: SurveyResults["questions"][number] | undefined,
): Headline | null {
  if (!result) return null;
  if (question.kind === "scale") return typeof result.mean !== "number" ? null : { mean: result.mean };
  const counts = result.counts ?? [];
  const total = counts.reduce((a, b) => a + b, 0);
  if (!total) return null;
  const top = counts.indexOf(Math.max(...counts));
  return { option: question.options?.[top] ?? "", percent: Math.round((counts[top]! / total) * 100) };
}

export const questionKindKey = (kind: QuestionKind) =>
  `survey.kind.${kind.replace(/_([a-z])/g, (_, c: string) => c.toUpperCase())}` as Key;
