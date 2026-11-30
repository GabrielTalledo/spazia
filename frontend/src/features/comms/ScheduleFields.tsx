// Programación de un boletín: semanal o mensual, día, hora de Lima y aviso del silencio nocturno (FE-31, DLT-015).
import { CalendarClock, MoonStar } from "lucide-react";
import { useId } from "react";
import { Field } from "../../components/ui/Field";
import { t } from "../../i18n";
import { OptionGroup } from "../identity/OptionGroup";
import { NativeSelect } from "../spaces/NativeSelect";
import type { Errors } from "./model";
import { isQuiet, scheduleOf, scheduleText, weekdayKey, type Frequency, type NewsletterDraft } from "./newsletterModel";
import { ONE_LINE } from "./parts";
import { localizeTimes } from "../../lib/datetime";

const WEEK = [1, 2, 3, 4, 5, 6, 7];
const MONTH = Array.from({ length: 28 }, (_, i) => i + 1);

export function ScheduleFields({
  draft,
  errors,
  onChange,
}: {
  draft: NewsletterDraft;
  errors: Errors;
  onChange: (change: Partial<NewsletterDraft>) => void;
}) {
  const id = useId();
  const weekly = draft.frequency === "weekly";
  return (
    <div className="grid gap-2">
      <OptionGroup<Frequency>
        label={t("news.form.frequency")}
        value={draft.frequency}
        columns={2}
        onChange={(frequency) => onChange({ frequency })}
        options={[
          { value: "weekly", label: t("news.form.weekly"), hint: t("news.form.weeklyHint") },
          { value: "monthly", label: t("news.form.monthly"), hint: t("news.form.monthlyHint") },
        ]}
      />
      <div className="grid gap-3 sm:grid-cols-2">
        <Field id={`${id}-d`} label={t(weekly ? "news.form.weekday" : "news.form.monthDay")}>
          <NativeSelect
            id={`${id}-d`}
            value={weekly ? draft.weekday : draft.monthDay}
            onChange={(e) => onChange({ [weekly ? "weekday" : "monthDay"]: Number(e.target.value) })}
          >
            {(weekly ? WEEK : MONTH).map((day) => (
              <option key={day} value={day}>
                {weekly ? t(weekdayKey(day)) : day}
              </option>
            ))}
          </NativeSelect>
        </Field>
        <Field id={`${id}-h`} label={t("news.form.time")} error={errors.time && t(errors.time)}>
          <input
            id={`${id}-h`}
            type="time"
            className={ONE_LINE}
            value={draft.time}
            aria-invalid={Boolean(errors.time)}
            aria-describedby={`${id}-h-err`}
            onChange={(e) => onChange({ time: e.target.value })}
          />
        </Field>
      </div>
      {draft.time ? (
        <p
          role="status"
          className="flex items-start gap-1.5 rounded-control bg-accent-soft px-2 py-1.5 text-sm text-fg"
        >
          <CalendarClock size={14} aria-hidden="true" className="mt-0.5 shrink-0 text-accent" />
          {t("news.form.summary", { when: scheduleText(scheduleOf(draft)) })}
        </p>
      ) : null}
      {isQuiet(draft.time) ? (
        <p className="flex items-start gap-1.5 text-xs text-fg-2">
          <MoonStar size={14} aria-hidden="true" className="shrink-0" />
          {localizeTimes(t("news.form.quiet"))}
        </p>
      ) : null}
    </div>
  );
}
