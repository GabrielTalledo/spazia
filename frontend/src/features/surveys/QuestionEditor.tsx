// Una pregunta del editor: texto, tipo, opciones y orden (FE-38).
import { ArrowDown, ArrowUp, Plus, Trash2, X } from "lucide-react";
import { useId } from "react";
import { Button } from "../../components/ui/Button";
import { Field } from "../../components/ui/Field";
import { t } from "../../i18n";
import type { Errors } from "../comms/model";
import { ONE_LINE } from "../comms/parts";
import { NativeSelect } from "../spaces/NativeSelect";
import { MAX_OPTIONS, MIN_OPTIONS, questionKindKey, type QuestionDraft, type QuestionKind } from "./model";

const KINDS: QuestionKind[] = ["single_choice", "scale"];

function Options({
  question,
  error,
  onChange,
}: {
  question: QuestionDraft;
  error?: string;
  onChange: (options: string[]) => void;
}) {
  const id = useId();
  const { options } = question;
  return (
    <div className="grid gap-1">
      {options.map((option, i) => (
        <div key={i} className="flex items-center gap-1">
          <input
            className={ONE_LINE}
            maxLength={80}
            value={option}
            aria-label={t("survey.option", { n: i + 1 })}
            placeholder={t("survey.option", { n: i + 1 })}
            aria-invalid={Boolean(error)}
            aria-describedby={error ? `${id}-err` : undefined}
            onChange={(e) => onChange(options.map((o, j) => (j === i ? e.target.value : o)))}
          />
          <Button
            type="button"
            variant="ghost"
            size="icon"
            disabled={options.length <= MIN_OPTIONS}
            aria-label={t("survey.removeOption", { n: i + 1 })}
            onClick={() => onChange(options.filter((_, j) => j !== i))}
          >
            <X size={14} aria-hidden="true" />
          </Button>
        </div>
      ))}
      {error ? (
        <p id={`${id}-err`} className="text-xs text-critical-fg">
          {error}
        </p>
      ) : null}
      {options.length < MAX_OPTIONS ? (
        <Button type="button" variant="ghost" className="justify-self-start" onClick={() => onChange([...options, ""])}>
          <Plus size={14} aria-hidden="true" />
          {t("survey.addOption")}
        </Button>
      ) : null}
    </div>
  );
}

export function QuestionEditor({
  question,
  index,
  total,
  errors,
  onChange,
  onMove,
  onRemove,
}: {
  question: QuestionDraft;
  index: number;
  total: number;
  errors: Errors;
  onChange: (change: Partial<QuestionDraft>) => void;
  onMove: (step: -1 | 1) => void;
  onRemove: () => void;
}) {
  const id = useId();
  const n = index + 1;
  const prompt = errors[`q${question.uid}`];
  const options = errors[`o${question.uid}`];
  const actions = [
    { label: "survey.moveUp", icon: ArrowUp, disabled: index === 0, run: () => onMove(-1) },
    { label: "survey.moveDown", icon: ArrowDown, disabled: index === total - 1, run: () => onMove(1) },
    { label: "survey.removeQuestion", icon: Trash2, disabled: total === 1, run: onRemove },
  ] as const;
  return (
    <fieldset className="motion-fade grid min-w-0 gap-2 rounded-control border border-border p-2 starting:opacity-0">
      <legend className="sr-only">{t("survey.question", { n })}</legend>
      <div className="flex items-center justify-between gap-2">
        <p aria-hidden="true" className="text-sm font-semibold text-fg">
          {t("survey.question", { n })}
        </p>
        <div className="flex">
          {actions.map(({ label, icon: Icon, disabled, run }) => (
            <Button
              key={label}
              type="button"
              variant="ghost"
              size="icon"
              disabled={disabled}
              aria-label={t(label, { n })}
              onClick={run}
            >
              <Icon size={14} aria-hidden="true" />
            </Button>
          ))}
        </div>
      </div>
      <Field id={`${id}-p`} label={t("survey.field.prompt")} error={prompt && t(prompt)}>
        <input
          id={`${id}-p`}
          className={ONE_LINE}
          maxLength={200}
          value={question.prompt}
          aria-invalid={Boolean(prompt)}
          aria-describedby={`${id}-p-err`}
          onChange={(e) => onChange({ prompt: e.target.value })}
        />
      </Field>
      <Field id={`${id}-k`} label={t("survey.field.kind")}>
        <NativeSelect
          id={`${id}-k`}
          value={question.kind}
          onChange={(e) => onChange({ kind: e.target.value as QuestionKind })}
        >
          {KINDS.map((kind) => (
            <option key={kind} value={kind}>
              {t(questionKindKey(kind))}
            </option>
          ))}
        </NativeSelect>
      </Field>
      {question.kind === "single_choice" ? (
        <Options question={question} error={options && t(options)} onChange={(next) => onChange({ options: next })} />
      ) : null}
    </fieldset>
  );
}
