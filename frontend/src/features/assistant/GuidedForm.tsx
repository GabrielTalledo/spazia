// Parámetros de una consulta guiada (SPEC-019 R9): solo los campos que la consulta declara, con sus errores enlazados.
import { useId, useState, type FormEvent } from "react";
import { Button } from "../../components/ui/Button";
import { Field } from "../../components/ui/Field";
import { t, type MessageKey } from "../../i18n";
import { variableName } from "../../routes/panel/lib/format";
import { NativeSelect } from "../spaces/NativeSelect";
import type { GuidedQuery, GuidedRun } from "./api";
import { fieldsOf, initialValues, toRun, validate, type GuidedValues } from "./guided";

const LABEL: Record<keyof GuidedValues, MessageKey> = {
  date: "assistant.guided.date",
  from: "assistant.guided.from",
  to: "assistant.guided.to",
  duration: "assistant.guided.duration",
  variable: "assistant.guided.variable",
};
const CONTROL =
  "h-(--control-h) w-full rounded-control border border-border-strong bg-surface px-2.5 text-base text-fg transition-colors duration-(--dur-fast) hover:bg-hover aria-invalid:border-critical";

interface Props {
  query: GuidedQuery;
  spaceId: string;
  variables: string[];
  busy: boolean;
  onRun: (body: GuidedRun) => void;
}

export function GuidedForm({ query, spaceId, variables, busy, onRun }: Props) {
  const id = useId();
  const [values, setValues] = useState(() => initialValues(Date.now()));
  const [errors, setErrors] = useState<ReturnType<typeof validate>>({});
  const filled = { ...values, variable: values.variable || (variables[0] ?? "") };

  const submit = (event: FormEvent) => {
    event.preventDefault();
    const found = validate(query, filled);
    setErrors(found);
    if (Object.keys(found).length === 0) onRun(toRun(query, filled, spaceId));
  };

  const control = (field: keyof GuidedValues) => {
    const props = {
      id: `${id}-${field}`,
      "aria-invalid": errors[field] ? true : undefined,
      "aria-describedby": errors[field] ? `${id}-${field}-err` : undefined,
    };
    const change = (value: string) => setValues((v) => ({ ...v, [field]: value }));
    if (field === "variable")
      return (
        <NativeSelect {...props} value={filled.variable} onChange={(e) => change(e.target.value)}>
          {variables.map((code) => (
            <option key={code} value={code}>
              {variableName(code)}
            </option>
          ))}
        </NativeSelect>
      );
    return (
      <input
        {...props}
        type={field === "duration" ? "number" : "date"}
        min={field === "duration" ? 30 : undefined}
        max={field === "duration" ? 240 : undefined}
        step={field === "duration" ? 30 : undefined}
        value={values[field]}
        onChange={(e) => change(e.target.value)}
        className={CONTROL}
      />
    );
  };

  return (
    <form noValidate onSubmit={submit} className="grid gap-2">
      <div className="grid items-start gap-2 sm:grid-cols-2">
        {fieldsOf(query).map(({ field }) => (
          <Field
            key={field}
            id={`${id}-${field}`}
            label={t(LABEL[field])}
            error={errors[field] ? t(errors[field]) : undefined}
          >
            {control(field)}
          </Field>
        ))}
      </div>
      <Button type="submit" className="justify-self-start" disabled={busy || !spaceId}>
        {t(busy ? "assistant.guided.running" : "assistant.guided.run")}
      </Button>
    </form>
  );
}
