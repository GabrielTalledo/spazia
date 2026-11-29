// Nombre, descripción, dirección web, mínimo de datos por cifra y periodo del conjunto (FE-90).
import { useId, type ComponentProps } from "react";
import { Field } from "../../components/ui/Field";
import { Textarea } from "../../components/ui/Textarea";
import { t, type Key } from "../../i18n";
import { ONE_LINE } from "../comms/parts";
import type { DraftProps } from "./ContentFields";
import { MIN_K, slugify } from "./model";

function Input({
  labelKey,
  hintKey,
  error,
  ...props
}: ComponentProps<"input"> & { labelKey: Key; hintKey?: Key; error?: Key }) {
  const id = useId();
  return (
    <Field id={id} label={t(labelKey)} hint={hintKey && t(hintKey)} error={error && t(error)}>
      <input
        id={id}
        className={ONE_LINE}
        aria-invalid={Boolean(error)}
        aria-describedby={`${id}-hint ${id}-err`}
        {...props}
      />
    </Field>
  );
}

export function DescribeFields({ draft, errors, onChange, isNew }: DraftProps & { isNew: boolean }) {
  const id = useId();
  // La dirección sigue al nombre mientras la persona no la haya escrito a mano.
  const rename = (title: string) =>
    onChange({ title, ...(isNew && draft.slug === slugify(draft.title) ? { slug: slugify(title) } : {}) });
  return (
    <>
      <Input
        labelKey="od.form.title"
        error={errors.title}
        maxLength={120}
        value={draft.title}
        onChange={(e) => rename(e.target.value)}
      />
      {isNew ? (
        <Input
          labelKey="od.form.address"
          hintKey="od.form.addressHint"
          error={errors.slug}
          maxLength={60}
          value={draft.slug}
          onChange={(e) => onChange({ slug: e.target.value })}
        />
      ) : null}
      <Field id={`${id}-d`} label={t("od.form.description")} error={errors.description && t(errors.description)}>
        <Textarea
          id={`${id}-d`}
          maxLength={1000}
          value={draft.description}
          aria-describedby={`${id}-d-err`}
          onChange={(e) => onChange({ description: e.target.value })}
        />
      </Field>
      <div className="grid gap-3 sm:grid-cols-2">
        <Input
          labelKey="od.form.from"
          error={errors.from}
          type="date"
          disabled={!isNew}
          value={draft.from}
          onChange={(e) => onChange({ from: e.target.value })}
        />
        <Input
          labelKey="od.form.to"
          error={errors.to}
          type="date"
          value={draft.to}
          onChange={(e) => onChange({ to: e.target.value })}
        />
      </div>
      <Input
        labelKey="od.form.k"
        hintKey="od.form.kHint"
        error={errors.k}
        type="number"
        min={MIN_K}
        step={1}
        value={draft.k}
        onChange={(e) => onChange({ k: e.target.value })}
      />
    </>
  );
}
