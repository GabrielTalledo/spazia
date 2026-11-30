// Repaso de las encuestas que no están en el panel y avance de quien responde, con los resultados agregados (FE-38).
// Base: las tarjetas de resumen de las estadísticas del prototipo; él no tenía encuestas (DLT-029).
import { Badge } from "../../components/ui/Badge";
import { Progress } from "../../components/ui/Progress";
import { t } from "../../i18n";
import { formatInstant } from "../comms/model";
import { Box } from "../comms/parts";
import { usePrefs } from "../../theme/usePrefs";
import { useManyResults } from "./api";
import { headline, SURVEY_TONE, type Survey, type SurveyQuestion, type SurveyResults } from "./model";

const MEAN = new Intl.NumberFormat("es-PE", { maximumFractionDigits: 1 });
const stateOf = (s: Survey) => s.status ?? "draft";

const responsesText = (count: number) =>
  t(count === 1 ? "survey.overview.responsesOne" : "survey.overview.responses", { count });

/** De un borrador o de lo que falta responder, cómo se contesta; de una publicada, lo más destacado de la pregunta. */
function insight(question: SurveyQuestion, results: SurveyResults, asks: boolean) {
  if (asks) return question.kind === "scale" ? t("survey.kind.scale") : (question.options ?? []).join(", ");
  const top = headline(
    question,
    results.questions.find((r) => r.question_id === question.question_id),
  );
  if (!top) return t("survey.digest.few");
  return "mean" in top
    ? t("survey.digest.mean", { mean: MEAN.format(top.mean) })
    : t("survey.digest.top", { option: top.option, percent: top.percent });
}

const NO_RESULTS: SurveyResults = { response_count: 0, suppressed: false, questions: [] };

function Entry({
  survey,
  results,
  preview,
  closes,
  onOpen,
}: {
  closes?: string;
  preview?: boolean;
  survey: Survey;
  results: SurveyResults | undefined;
  onOpen: () => void;
}) {
  const asks = preview || stateOf(survey) === "draft";
  const data = asks ? NO_RESULTS : results;
  return (
    <li className="grid content-start gap-1">
      <div className="flex min-w-0 flex-wrap items-center gap-2">
        <h3 className="min-w-0 text-sm font-medium text-fg">
          <button
            type="button"
            onClick={onOpen}
            className="min-h-6 max-w-full rounded-control text-left break-words underline-offset-2 hover:underline"
          >
            {survey.title}
          </button>
        </h3>
        <Badge tone={SURVEY_TONE[stateOf(survey)]}>{t(`survey.state.${stateOf(survey)}`)}</Badge>
        {!asks && data ? (
          <span className="num ml-auto text-xs text-fg-2">{responsesText(data.response_count)}</span>
        ) : null}
      </div>
      {closes ? <p className="num text-xs text-fg-2">{closes}</p> : null}
      {!data ? (
        <p className="text-xs text-fg-2">{t("survey.digest.loading")}</p>
      ) : data.suppressed ? (
        <p className="text-xs text-fg-2">{t("survey.digest.few")}</p>
      ) : (
        <ol className="grid divide-y divide-border">
          {survey.questions.map((q, i) => (
            <li key={q.question_id ?? i} className="flex flex-wrap items-baseline justify-between gap-x-3 py-1">
              <span className="min-w-0 flex-1 basis-56 text-sm break-words text-fg">{`${i + 1}. ${q.prompt}`}</span>
              <span className="num text-xs break-words text-fg-2">{insight(q, data, asks)}</span>
            </li>
          ))}
        </ol>
      )}
    </li>
  );
}

/** Tope del repaso: las demás se consultan eligiéndolas en la lista. */
const DIGEST = 6;

/** Todo menos la encuesta abierta en el panel, para no repetir sus cifras. Con `preview` no pide resultados. */
export function SurveyDigest({
  spaceId,
  surveys,
  selected,
  title,
  preview,
  limit = DIGEST,
  onOpen,
}: {
  spaceId: string;
  surveys: Survey[];
  selected?: string;
  title?: string;
  preview?: boolean;
  limit?: number;
  onOpen: (surveyId: string) => void;
}) {
  const shown = surveys.filter((s) => s.survey_id !== selected).slice(0, limit);
  const withData = preview ? [] : shown.filter((s) => stateOf(s) !== "draft").map((s) => s.survey_id ?? "");
  const results = useManyResults(spaceId, withData);
  const hour12 = usePrefs().hourFormat === "12h";
  /** Solo de otros espacios: las fechas del espacio abierto ya están en su tabla. */
  const closing = (s: Survey) => {
    if (!title) return undefined;
    return s.closes_at ? t("survey.digest.closes", { date: formatInstant(s.closes_at, hour12) }) : t("survey.noClose");
  };
  if (!shown.length) return null;
  return (
    <Box title={title ?? t(selected ? "survey.digest.others" : "survey.digest.title")}>
      <ul className="grid gap-3">
        {shown.map((s) => (
          <Entry
            key={s.survey_id}
            survey={s}
            preview={preview}
            closes={closing(s)}
            results={results[withData.indexOf(s.survey_id ?? "")]}
            onOpen={() => onOpen(s.survey_id ?? "")}
          />
        ))}
      </ul>
    </Box>
  );
}

export function MySurveys({ surveys, space, more }: { surveys: Survey[]; space: string; more: boolean }) {
  const count = surveys.length;
  const done = surveys.filter((s) => s.answered).length;
  const progress = t(count === 1 ? "survey.mine.progressOne" : "survey.mine.progress", { done, count, space });
  return (
    <Box
      title={t("survey.mine.title")}
      aside={more ? <span className="num text-xs text-fg-2">{t("survey.overview.loaded", { count })}</span> : null}
    >
      <p className="num text-sm text-fg">{progress}</p>
      <Progress value={done} max={count} aria-label={progress} />
      {done === count ? <p className="text-xs text-fg-2">{t("survey.mine.done")}</p> : null}
    </Box>
  );
}
