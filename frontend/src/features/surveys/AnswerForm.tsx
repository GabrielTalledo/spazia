// Respuesta de una persona: una elección por pregunta, todas obligatorias, envío único y anónimo (FE-38).
import { CircleCheck, ShieldCheck } from "lucide-react";
import { useId, useState } from "react";
import { Button } from "../../components/ui/Button";
import { EmptyState } from "../../components/ui/EmptyState";
import { Skeleton } from "../../components/ui/Skeleton";
import { t } from "../../i18n";
import { Box } from "../comms/parts";
import { Toast } from "../notifications/parts";
import { answerFailure, useRespond, useSurvey } from "./api";
import { ChoiceField } from "./ChoiceField";
import { missingAnswers, responseBody, type Answers, type Survey } from "./model";

function Questions({ spaceId, survey, onClose }: { spaceId: string; survey: Survey; onClose: () => void }) {
  const id = useId();
  const [answers, setAnswers] = useState<Answers>({});
  const [missing, setMissing] = useState<string[]>([]);
  const respond = useRespond(spaceId, survey.survey_id ?? "");
  const submit = () => {
    const pending = missingAnswers(survey, answers);
    setMissing(pending);
    if (pending.length) {
      const first = survey.questions.findIndex((q) => q.question_id === pending[0]);
      document.querySelector<HTMLInputElement>(`input[name="${id}-${first}"]`)?.focus();
      return;
    }
    respond.mutate(responseBody(survey, answers));
  };

  if (respond.isSuccess)
    return <EmptyState icon={CircleCheck} title={t("survey.answer.thanks")} hint={t("survey.answer.thanksHint")} />;
  return (
    <form
      noValidate
      className="grid gap-4"
      onSubmit={(e) => {
        e.preventDefault();
        submit();
      }}
    >
      {survey.questions.map((q, i) => {
        const questionId = q.question_id ?? "";
        return (
          <ChoiceField
            key={questionId}
            name={`${id}-${i}`}
            number={i + 1}
            question={q}
            value={answers[questionId]}
            error={missing.includes(questionId) ? t("survey.answer.missing") : undefined}
            onChange={(value) => {
              setAnswers((a) => ({ ...a, [questionId]: value }));
              setMissing((m) => m.filter((x) => x !== questionId));
            }}
          />
        );
      })}
      <Toast text={respond.error ? t(answerFailure(respond.error)) : null} error collapse />
      <p className="flex items-start gap-1.5 text-xs text-fg-2">
        <ShieldCheck size={14} aria-hidden="true" className="shrink-0" />
        {t("survey.answer.anonymous")}
      </p>
      <div className="flex flex-wrap justify-end gap-2">
        <Button type="button" variant="ghost" className="xl:hidden" onClick={onClose}>
          {t("survey.close")}
        </Button>
        <Button type="submit" disabled={respond.isPending}>
          {t("survey.answer.send")}
        </Button>
      </div>
    </form>
  );
}

export function AnswerForm({ spaceId, surveyId, onClose }: { spaceId: string; surveyId: string; onClose: () => void }) {
  const survey = useSurvey(spaceId, surveyId);
  const body = () => {
    if (survey.isError) return <p className="text-sm text-critical-fg">{t("survey.error")}</p>;
    if (!survey.data) return <Skeleton className="h-40" />;
    // `answered` también cambia al enviar: entonces se muestra el agradecimiento sin volver a preguntar.
    if (survey.data.answered)
      return <EmptyState icon={CircleCheck} title={t("survey.answer.thanks")} hint={t("survey.answer.thanksHint")} />;
    return <Questions spaceId={spaceId} survey={survey.data} onClose={onClose} />;
  };
  return <Box title={survey.data?.title ?? t("survey.title")}>{body()}</Box>;
}
