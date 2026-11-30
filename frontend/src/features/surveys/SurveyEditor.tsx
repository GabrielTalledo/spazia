// Editor de un borrador de encuesta: título, cierre, 1 a 5 preguntas, guardar y publicar con confirmación (FE-38).
// Base: el editor de avisos y la lista editable de pasos del `JobEditor` del MVP.
import { Plus } from "lucide-react";
import { useId, useState } from "react";
import { Button } from "../../components/ui/Button";
import { Field } from "../../components/ui/Field";
import { t, type Key } from "../../i18n";
import { useNow } from "../../routes/panel/hooks/useNow";
import type { Errors } from "../comms/model";
import { ConfirmDialog } from "../comms/ConfirmDialog";
import { Box, ONE_LINE } from "../comms/parts";
import { Toast } from "../notifications/parts";
import { surveyFailure, useSurveyWrite } from "./api";
import {
  blankQuestion,
  MAX_QUESTIONS,
  move,
  surveyBody,
  surveyDraft,
  validateSurvey,
  type QuestionDraft,
  type Survey,
} from "./model";
import { focusFirstInvalid } from "../comms/focusInvalid";
import { QuestionEditor } from "./QuestionEditor";

function useDraft(survey: Survey | null) {
  const [d, setD] = useState(() => surveyDraft(survey));
  const questions = (next: (q: QuestionDraft[]) => QuestionDraft[]) =>
    setD((x) => ({ ...x, questions: next(x.questions) }));
  return {
    d,
    set: (change: Partial<typeof d>) => setD((x) => ({ ...x, ...change })),
    change: (uid: number, change: Partial<QuestionDraft>) =>
      questions((all) => all.map((q) => (q.uid === uid ? { ...q, ...change } : q))),
    reorder: (index: number, step: -1 | 1) => questions((all) => move(all, index, step)),
    remove: (uid: number) => questions((all) => all.filter((q) => q.uid !== uid)),
    add: () => questions((all) => [...all, blankQuestion(Math.max(-1, ...all.map((q) => q.uid)) + 1)]),
  };
}

export function SurveyEditor({
  spaceId,
  survey,
  onClose,
  onDone,
}: {
  spaceId: string;
  survey: Survey | null;
  onClose: () => void;
  onDone: (text: string) => void;
}) {
  const id = useId();
  const form = useDraft(survey);
  const { d } = form;
  // Tras el primer intento, los errores se recalculan con cada cambio y desaparecen al corregir.
  const [tried, setTried] = useState(false);
  const [confirm, setConfirm] = useState(false);
  const now = useNow();
  const write = useSurveyWrite(spaceId);
  const [saved, setSaved] = useState(survey);

  const errors: Errors = tried ? validateSurvey(d, now) : {};
  const check = () => {
    setTried(true);
    return !Object.keys(validateSurvey(d, now)).length;
  };
  const run = (action: "save" | "publish") => {
    setConfirm(false);
    const done: Key = action === "save" ? "survey.done.saved" : "survey.done.published";
    write.mutate(
      { action, surveyId: saved?.survey_id, version: saved?.version, body: surveyBody(d), onSaved: setSaved },
      { onSuccess: () => onDone(t(done)) },
    );
  };

  return (
    <Box title={t(survey ? "survey.edit" : "survey.new")}>
      <form
        noValidate
        className="grid gap-3"
        onSubmit={(e) => {
          e.preventDefault();
          if (check()) run("save");
          else focusFirstInvalid(e.currentTarget);
        }}
      >
        <Field id={`${id}-t`} label={t("survey.field.title")} error={errors.title && t(errors.title)}>
          <input
            id={`${id}-t`}
            className={ONE_LINE}
            maxLength={120}
            value={d.title}
            aria-invalid={Boolean(errors.title)}
            aria-describedby={`${id}-t-err`}
            onChange={(e) => form.set({ title: e.target.value })}
          />
        </Field>
        <Field
          id={`${id}-c`}
          label={t("survey.field.closes")}
          hint={t("survey.field.closesHint")}
          error={errors.closes && t(errors.closes)}
        >
          <input
            id={`${id}-c`}
            type="datetime-local"
            className={ONE_LINE}
            value={d.closes}
            aria-invalid={Boolean(errors.closes)}
            aria-describedby={`${id}-c-hint ${id}-c-err`}
            onChange={(e) => form.set({ closes: e.target.value })}
          />
        </Field>
        {d.questions.map((q, i) => (
          <QuestionEditor
            key={q.uid}
            question={q}
            index={i}
            total={d.questions.length}
            errors={errors}
            onChange={(change) => form.change(q.uid, change)}
            onMove={(step) => form.reorder(i, step)}
            onRemove={() => form.remove(q.uid)}
          />
        ))}
        <div className="flex flex-wrap items-center justify-between gap-2">
          <Button type="button" variant="outline" disabled={d.questions.length >= MAX_QUESTIONS} onClick={form.add}>
            <Plus size={14} aria-hidden="true" />
            {t("survey.addQuestion")}
          </Button>
          <p role="status" className="num text-xs text-fg-2">
            {t("survey.count", { count: d.questions.length })}
          </p>
        </div>
        <Toast text={write.error ? t(surveyFailure(write.error)) : null} error collapse />
        <div className="flex flex-wrap justify-end gap-2">
          {/* En escritorio el panel es fijo; una encuesta nueva sí se puede descartar. */}
          <Button type="button" variant="ghost" className={survey ? "xl:hidden" : undefined} onClick={onClose}>
            {t(survey ? "survey.close" : "survey.cancel")}
          </Button>
          <Button type="submit" variant="outline" disabled={write.isPending}>
            {t("survey.save")}
          </Button>
          <Button
            type="button"
            disabled={write.isPending}
            onClick={(e) => (check() ? setConfirm(true) : focusFirstInvalid(e.currentTarget))}
          >
            {t("survey.publish")}
          </Button>
        </div>
      </form>
      <ConfirmDialog
        open={confirm}
        heading={t("survey.confirm.publish")}
        detail={t("survey.confirm.publishHint")}
        back={t("survey.confirm.back")}
        action={t("survey.publish")}
        onClose={() => setConfirm(false)}
        onConfirm={() => run("publish")}
      />
    </Box>
  );
}
