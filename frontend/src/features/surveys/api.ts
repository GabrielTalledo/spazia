// Lecturas y escrituras de las encuestas con los tipos de contracts/openapi (FE-38).
import { useMutation, useQueries, useQuery, useQueryClient } from "@tanstack/react-query";
import { getJson, ProblemError } from "../../api/http";
import type { Key } from "../../i18n";
import { id, send } from "../comms/api";
import { usePages } from "../comms/pages";
import type { Survey, SurveyPatch, SurveyResponseSubmit, SurveyResults } from "./model";

const base = (spaceId: string) => `/api/v1/spaces/${id(spaceId)}/surveys`;
const one = (spaceId: string, surveyId: string) => `${base(spaceId)}/${id(surveyId)}`;

export const useSurveys = (spaceId: string) => usePages<Survey>(["surveys", spaceId], base(spaceId));

export const useSurvey = (spaceId: string, surveyId: string) =>
  useQuery({
    queryKey: ["surveys", spaceId, surveyId],
    queryFn: ({ signal }) => getJson<Survey>(one(spaceId, surveyId), { signal }),
  });

const resultsQuery = (spaceId: string, surveyId: string) => ({
  queryKey: ["surveys", spaceId, surveyId, "results"],
  queryFn: ({ signal }: { signal: AbortSignal }) =>
    getJson<SurveyResults>(`${one(spaceId, surveyId)}/results`, { signal }),
  staleTime: 30_000,
});

export const useResults = (spaceId: string, surveyId: string) => useQuery(resultsQuery(spaceId, surveyId));

/** Resultados de varias encuestas, en el mismo orden; comparte la caché con el panel de la elegida. */
export const useManyResults = (spaceId: string, surveyIds: readonly string[]) =>
  useQueries({ queries: surveyIds.map((surveyId) => resultsQuery(spaceId, surveyId)) }).map((q) => q.data);

/** Primera página de cada espacio; la clave cae bajo la del espacio, así que publicar o responder la refresca. */
export const useSurveysBySpace = (spaceIds: readonly string[]) =>
  useQueries({
    queries: spaceIds.map((spaceId) => ({
      queryKey: ["surveys", spaceId, "first-page"],
      queryFn: ({ signal }: { signal: AbortSignal }) =>
        getJson<{ items: Survey[]; next_cursor?: string | null }>(base(spaceId), { signal }),
      staleTime: 30_000,
    })),
  });

export type SurveyWrite =
  | {
      action: "save" | "publish";
      surveyId?: string;
      version?: number;
      body: Omit<SurveyPatch, "expected_version">;
      /** Avisa lo guardado: si publicar falla, el siguiente intento actualiza ese borrador y no crea otro. */
      onSaved?: (saved: Survey) => void;
    }
  | { action: "close"; surveyId: string };

/** Publicar guarda primero el borrador, para que lo publicado sea lo que se ve en pantalla. */
async function write(spaceId: string, w: SurveyWrite): Promise<Survey> {
  if (w.action === "close") return send<Survey>("POST", `${one(spaceId, w.surveyId)}/close`);
  const saved = w.surveyId
    ? await send<Survey>("PATCH", one(spaceId, w.surveyId), { ...w.body, expected_version: w.version ?? 0 })
    : await send<Survey>("POST", base(spaceId), w.body);
  w.onSaved?.(saved);
  return w.action === "publish" ? send<Survey>("POST", `${one(spaceId, saved.survey_id ?? "")}/publish`) : saved;
}

export function useSurveyWrite(spaceId: string) {
  const qc = useQueryClient();
  return useMutation({
    mutationFn: (w: SurveyWrite) => write(spaceId, w),
    onSettled: () => void qc.invalidateQueries({ queryKey: ["surveys", spaceId] }),
  });
}

export function useRespond(spaceId: string, surveyId: string) {
  const qc = useQueryClient();
  return useMutation({
    mutationFn: (body: SurveyResponseSubmit) => send<void>("POST", `${one(spaceId, surveyId)}/responses`, body),
    onSettled: () => void qc.invalidateQueries({ queryKey: ["surveys", spaceId] }),
  });
}

const WRITE_ERRORS: Record<string, Key> = {
  survey_too_long: "survey.err.long",
  survey_question_invalid: "survey.err.question",
  survey_not_draft: "survey.err.notDraft",
  survey_not_open: "survey.err.notOpen",
  version_conflict: "survey.err.conflict",
};
const ANSWER_ERRORS: Record<string, Key> = {
  already_answered: "survey.answer.already",
  survey_not_open: "survey.answer.closed",
  answer_invalid: "survey.answer.invalid",
};

const codeOf = (e: unknown) => (e instanceof ProblemError ? (e.problem.code ?? "") : "");
export const surveyFailure = (e: unknown): Key => WRITE_ERRORS[codeOf(e)] ?? "survey.err.save";
export const answerFailure = (e: unknown): Key => ANSWER_ERRORS[codeOf(e)] ?? "survey.answer.failed";
