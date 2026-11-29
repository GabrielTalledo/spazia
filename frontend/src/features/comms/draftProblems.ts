// Rechazos de «Redactar con el asistente» (FE-114, FE-96): un 400 se traduce, campo por campo, al motivo del catálogo
// que se muestra junto al campo; nunca se muestra el texto crudo del servidor.
import { ApiError, ProblemError } from "../../api/http";
import type { Key } from "../../i18n";

export type DraftField = "summary" | "audience" | "range";
export type DraftProblems = Partial<Record<DraftField, Key>>;

const BY_FIELD: Record<string, [DraftField, Key]> = {
  "fact.summary": ["summary", "assistant.draft.summaryInvalid"],
  audience: ["audience", "assistant.draft.audienceInvalid"],
  "fact.starts_at": ["range", "assistant.draft.rangeInvalid"],
  "fact.ends_at": ["range", "assistant.draft.rangeInvalid"],
};

/** Motivos por campo de un 400 de validación; vacío si el error no es de validación o no nombra campos conocidos. */
export function draftProblems(error: unknown): DraftProblems {
  if (!(error instanceof ProblemError) || error.status !== 400) return {};
  const out: DraftProblems = {};
  for (const issue of error.problem.errors ?? []) {
    const hit = BY_FIELD[issue.field];
    if (hit) out[hit[0]] = hit[1];
  }
  return out;
}

/** Mensaje general bajo el formulario según el rechazo. */
export function draftFailure(error: unknown): Key {
  if (!(error instanceof ApiError)) return "assistant.draft.error";
  if (error.status === 400)
    return Object.keys(draftProblems(error)).length ? "assistant.draft.invalid" : "assistant.draft.invalidOther";
  if (error.status === 403) return "assistant.draft.denied";
  return error.status === 429 ? "assistant.draft.rate" : "assistant.draft.error";
}
