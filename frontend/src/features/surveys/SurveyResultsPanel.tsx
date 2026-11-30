// Resultados agregados: total de respuestas, detalle por pregunta desde 5 respuestas y cierre de la encuesta (FE-38).
import { useState } from "react";
import { BarList } from "../../charts/BarList";
import { Button } from "../../components/ui/Button";
import { Progress } from "../../components/ui/Progress";
import { Skeleton } from "../../components/ui/Skeleton";
import { t } from "../../i18n";
import { ConfirmDialog } from "../comms/ConfirmDialog";
import { formatInstant } from "../comms/model";
import { Box } from "../comms/parts";
import { Toast } from "../notifications/parts";
import { usePrefs } from "../../theme/usePrefs";
import { surveyFailure, useResults, useSurveyWrite } from "./api";
import { bars, MIN_RESPONSES, type Survey, type SurveyResults } from "./model";

const MEAN = new Intl.NumberFormat("es-PE", { maximumFractionDigits: 1 });

function Questions({ survey, results }: { survey: Survey; results: SurveyResults }) {
  return (
    <ol className="grid gap-3">
      {survey.questions.map((q, i) => {
        const r = results.questions.find((x) => x.question_id === q.question_id);
        return (
          <li key={q.question_id ?? i} className="grid gap-1.5">
            <p className="text-sm font-medium break-words text-fg">{`${i + 1}. ${q.prompt}`}</p>
            {r?.counts ? (
              <BarList
                ariaLabel={q.prompt}
                items={bars(q, r.counts, (count, percent) => t("survey.share", { count, percent }))}
              />
            ) : null}
            {r && r.mean !== null ? (
              <p className="num text-xs text-fg-2">{t("survey.mean", { mean: MEAN.format(r.mean) })}</p>
            ) : null}
          </li>
        );
      })}
    </ol>
  );
}

/** El total y desde cuándo se recibe; la fecha de cierre queda en la lista. */
function Summary({ survey, count }: { survey: Survey; count: number }) {
  const hour12 = usePrefs().hourFormat === "12h";
  return (
    <div className="grid gap-0.5 rounded-control bg-sunken px-2 py-1.5">
      <div className="flex flex-wrap items-baseline justify-between gap-x-3">
        <p className="num text-lg font-semibold text-fg">
          {t(count === 1 ? "survey.overview.responsesOne" : "survey.overview.responses", { count })}
        </p>
        {survey.opens_at ? (
          <p className="num text-xs text-fg-2">
            {t("survey.results.since", { date: formatInstant(survey.opens_at, hour12) })}
          </p>
        ) : null}
      </div>
      <p className="text-xs text-fg-2">{t("survey.responsesFooter")}</p>
    </div>
  );
}

function Body({ spaceId, survey }: { spaceId: string; survey: Survey }) {
  const results = useResults(spaceId, survey.survey_id ?? "");
  if (results.isError) return <p className="text-sm text-critical-fg">{t("survey.resultsError")}</p>;
  const data = results.data;
  if (!data) return <Skeleton className="h-40" />;
  const left = MIN_RESPONSES - data.response_count;
  const missing = t(left === 1 ? "survey.suppressedProgressOne" : "survey.suppressedProgress", { count: left });
  return (
    <>
      <Summary survey={survey} count={data.response_count} />
      {data.suppressed ? (
        <div className="grid gap-1.5">
          <p className="text-sm text-fg">{t("survey.suppressed")}</p>
          <Progress value={data.response_count} max={MIN_RESPONSES} aria-label={missing} />
          {left > 0 ? <p className="num text-xs text-fg-2">{missing}</p> : null}
        </div>
      ) : (
        <Questions survey={survey} results={data} />
      )}
    </>
  );
}

export function SurveyResultsPanel({
  spaceId,
  survey,
  onClose,
  onDone,
}: {
  spaceId: string;
  survey: Survey;
  onClose: () => void;
  onDone: (text: string) => void;
}) {
  const write = useSurveyWrite(spaceId);
  const [confirm, setConfirm] = useState(false);
  const close = () => {
    setConfirm(false);
    write.mutate(
      { action: "close", surveyId: survey.survey_id ?? "" },
      { onSuccess: () => onDone(t("survey.done.closed")) },
    );
  };
  return (
    <Box title={t("survey.results")}>
      <p className="text-base font-semibold break-words text-fg">{survey.title}</p>
      <Body spaceId={spaceId} survey={survey} />
      <Toast text={write.error ? t(surveyFailure(write.error)) : null} error collapse />
      <div className="flex flex-wrap justify-end gap-2">
        <Button variant="ghost" className="xl:hidden" onClick={onClose}>
          {t("survey.close")}
        </Button>
        {survey.status === "open" ? (
          <Button variant="outline" disabled={write.isPending} onClick={() => setConfirm(true)}>
            {t("survey.closeSurvey")}
          </Button>
        ) : null}
      </div>
      <ConfirmDialog
        open={confirm}
        heading={t("survey.confirm.close")}
        detail={t("survey.confirm.closeHint")}
        back={t("survey.confirm.back")}
        action={t("survey.closeSurvey")}
        onClose={() => setConfirm(false)}
        onConfirm={close}
      />
    </Box>
  );
}
