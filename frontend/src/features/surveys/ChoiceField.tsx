// Opciones de una pregunta como radios nativos: lista o escala del 1 al 5 con objetivos amplios (FE-38, WCAG 2.5.8).
import { t } from "../../i18n";
import { cn } from "../../lib/cn";
import { SCALE, type SurveyQuestion } from "./model";

export function ChoiceField({
  name,
  number,
  question,
  value,
  error,
  onChange,
}: {
  name: string;
  number: number;
  question: SurveyQuestion;
  value: number | undefined;
  error?: string;
  onChange: (value: number) => void;
}) {
  const scale = question.kind === "scale";
  const choices = scale
    ? SCALE.map((n) => ({ value: n as number, label: String(n) }))
    : (question.options ?? []).map((label, i) => ({ value: i, label }));
  return (
    <fieldset aria-describedby={error ? `${name}-err` : undefined} className="grid min-w-0 gap-1.5">
      <legend className="mb-1.5 text-sm font-semibold break-words text-fg">{`${number}. ${question.prompt}`}</legend>
      <div className={scale ? "grid grid-cols-5 gap-1.5" : "grid gap-1.5"}>
        {choices.map((c) => (
          <label
            key={c.value}
            className={cn(
              "flex min-h-10 cursor-pointer items-center gap-2 rounded-control border px-2 text-sm text-fg transition-colors duration-(--dur-fast) ease-spazia",
              scale && "num justify-center gap-1.5",
              value === c.value
                ? "border-accent bg-accent-soft"
                : "border-border hover:border-border-strong hover:bg-hover",
            )}
          >
            <input
              type="radio"
              name={name}
              className="accent-(--color-accent)"
              checked={value === c.value}
              onChange={() => onChange(c.value)}
            />
            <span className="min-w-0 break-words">{c.label}</span>
          </label>
        ))}
      </div>
      {scale ? (
        <p className="flex justify-between text-xs text-fg-2">
          <span>{t("survey.answer.low")}</span>
          <span>{t("survey.answer.high")}</span>
        </p>
      ) : null}
      {error ? (
        <p id={`${name}-err`} className="text-xs text-critical-fg">
          {error}
        </p>
      ) : null}
    </fieldset>
  );
}
