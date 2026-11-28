// Contenido de un aviso: texto libre, o datos de la plantilla con la vista previa que redacta el servidor (FE-28, FE-33).
import { useId } from "react";
import { Field } from "../../components/ui/Field";
import { t } from "../../i18n";
import type { Rendered } from "./api";
import { variableLabel, type Errors } from "./model";
import { AREA, ONE_LINE } from "./parts";

export function TextFields({
  title,
  body,
  errors,
  onChange,
}: {
  title: string;
  body: string;
  errors: Errors;
  onChange: (change: { title?: string; body?: string }) => void;
}) {
  const id = useId();
  return (
    <>
      <Field id={`${id}-t`} label={t("comms.form.title")} error={errors.title && t(errors.title)}>
        <input
          id={`${id}-t`}
          className={ONE_LINE}
          maxLength={120}
          value={title}
          aria-invalid={Boolean(errors.title)}
          aria-describedby={`${id}-t-err`}
          onChange={(e) => onChange({ title: e.target.value })}
        />
      </Field>
      <Field id={`${id}-b`} label={t("comms.form.body")} error={errors.body && t(errors.body)}>
        <textarea
          id={`${id}-b`}
          className={AREA}
          maxLength={2000}
          value={body}
          aria-invalid={Boolean(errors.body)}
          aria-describedby={`${id}-b-err`}
          onChange={(e) => onChange({ body: e.target.value })}
        />
      </Field>
    </>
  );
}

const TYPE: Record<string, string> = { date: "date", start_time: "time", end_time: "time" };

export function TemplateFields({
  names,
  values,
  errors,
  preview,
  onChange,
}: {
  names: string[];
  values: Record<string, string>;
  errors: Errors;
  preview?: Rendered;
  onChange: (values: Record<string, string>) => void;
}) {
  const id = useId();
  return (
    <>
      <div className="grid gap-3 sm:grid-cols-2">
        {names.map((name) => {
          const error = errors[`variables.${name}`];
          return (
            <Field key={name} id={`${id}-${name}`} label={t(variableLabel(name))} error={error && t(error)}>
              <input
                id={`${id}-${name}`}
                type={TYPE[name] ?? "text"}
                className={ONE_LINE}
                maxLength={200}
                value={values[name] ?? ""}
                aria-invalid={Boolean(error)}
                aria-describedby={`${id}-${name}-err`}
                onChange={(e) => onChange({ ...values, [name]: e.target.value })}
              />
            </Field>
          );
        })}
      </div>
      <div aria-live="polite" className="grid gap-1 rounded-control border border-border bg-sunken p-2">
        <p className="text-xs font-medium text-fg-2">{t("comms.form.preview")}</p>
        {preview ? (
          <div className="motion-fade starting:opacity-0">
            <p className="text-sm font-semibold text-fg">{preview.title}</p>
            <p className="text-sm whitespace-pre-line text-fg">{preview.body}</p>
          </div>
        ) : (
          <p className="text-sm text-fg-2">{t("comms.form.previewPending")}</p>
        )}
      </div>
    </>
  );
}
