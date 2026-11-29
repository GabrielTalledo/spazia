// Alta, edición y duplicado de una plantilla de espacio (FE-81, SPEC-030 R5-R7) en un panel lateral.
// Base: `SpaceForm` (mismos campos generales, horario por día y resumen de errores) y el panel de alta de activos.
import { useState, type FormEvent } from "react";
import { Button } from "../../components/ui/Button";
import { Field } from "../../components/ui/Field";
import { Sheet, SheetContent, SheetDescription, SheetHeader, SheetTitle } from "../../components/ui/Sheet";
import { t } from "../../i18n";
import { useReturnFocus } from "../assets/useReturnFocus";
import { DAYS } from "./hours";
import { NativeSelect } from "./NativeSelect";
import { useSaveTemplate, type SpaceTemplate } from "./TemplateApi";
import {
  KIND_KEY,
  SPACE_KINDS,
  TEMPLATE_KINDS,
  draftOf,
  saveError,
  validate,
  type Errors,
  type TemplateDraft,
} from "./TemplateModel";
import { INPUT, PolicyFields, RulesField, VariablesField } from "./TemplateProfileFields";

export type FormMode = { kind: "new" } | { kind: "edit"; tpl: SpaceTemplate } | { kind: "copy"; tpl: SpaceTemplate };

function initial(mode: FormMode): TemplateDraft {
  if (mode.kind === "new") return draftOf();
  if (mode.kind === "copy") return draftOf(mode.tpl, t("templates.copyName", { name: mode.tpl.name }));
  return draftOf(mode.tpl);
}

export function TemplateForm({ mode, onDone }: { mode: FormMode; onDone: (saved?: "created" | "saved") => void }) {
  const save = useSaveTemplate();
  const returnFocus = useReturnFocus();
  const [d, setD] = useState(() => initial(mode));
  const [errors, setErrors] = useState<Errors>({});
  const set = (c: Partial<TemplateDraft>) => setD((x) => ({ ...x, ...c }));
  const editing = mode.kind === "edit";
  const err = (k: string) => (errors[k] ? t(errors[k].key, errors[k].params) : undefined);
  const inv = (id: string, k: string) => ({
    "aria-invalid": Boolean(errors[k]) || undefined,
    "aria-describedby": errors[k] ? `${id}-err` : undefined,
  });

  const submit = (e: FormEvent) => {
    e.preventDefault();
    const { errors: found, body } = validate(d);
    setErrors(found);
    if (!body) return;
    save.mutate(
      { id: editing ? mode.tpl.template_id : undefined, body },
      { onSuccess: () => onDone(editing ? "saved" : "created") },
    );
  };

  const invalid = Object.keys(errors).length > 0;
  return (
    <Sheet open onOpenChange={(o) => !o && onDone()}>
      <SheetContent className="w-[min(96vw,44rem)]" onCloseAutoFocus={returnFocus}>
        <SheetHeader>
          <SheetTitle>
            {editing ? t("templates.form.editTitle", { name: mode.tpl.name }) : t("templates.form.newTitle")}
          </SheetTitle>
          <SheetDescription>{t("templates.form.description")}</SheetDescription>
        </SheetHeader>
        <form onSubmit={submit} noValidate className="flex flex-col gap-4 overflow-y-auto p-(--pad-card)">
          {invalid || save.isError ? (
            <p role="alert" className="rounded-inner bg-critical-bg px-3 py-2 text-sm text-critical-fg">
              {invalid ? t("templates.err.summary") : t(saveError(save.error))}
            </p>
          ) : null}
          <div className="grid gap-3 sm:grid-cols-2">
            <Field id="tpl-name" label={t("templates.form.name")} error={err("name")}>
              <input
                id="tpl-name"
                value={d.name}
                maxLength={80}
                onChange={(e) => set({ name: e.target.value })}
                className={INPUT}
                {...inv("tpl-name", "name")}
              />
            </Field>
            <Field id="tpl-kind" label={t("templates.form.kind")}>
              <NativeSelect
                id="tpl-kind"
                value={d.kind}
                disabled={editing}
                onChange={(e) => set({ kind: e.target.value as TemplateDraft["kind"] })}
              >
                {TEMPLATE_KINDS.map((k) => (
                  <option key={k} value={k}>
                    {t(KIND_KEY[k])}
                  </option>
                ))}
              </NativeSelect>
            </Field>
            <Field id="tpl-space" label={t("templates.form.spaceKind")}>
              <NativeSelect
                id="tpl-space"
                value={d.spaceKind}
                onChange={(e) => set({ spaceKind: e.target.value as TemplateDraft["spaceKind"] })}
              >
                {SPACE_KINDS.map((k) => (
                  <option key={k} value={k}>
                    {t(`templates.space.${k}`)}
                  </option>
                ))}
              </NativeSelect>
            </Field>
            <Field id="tpl-capacity" label={t("templates.form.capacity")} error={err("capacity")}>
              <input
                id="tpl-capacity"
                inputMode="numeric"
                value={d.capacity}
                onChange={(e) => set({ capacity: e.target.value })}
                className={`num ${INPUT}`}
                {...inv("tpl-capacity", "capacity")}
              />
            </Field>
            <Field id="tpl-tz" label={t("templates.form.timezone")} error={err("timezone")}>
              <input
                id="tpl-tz"
                value={d.timezone}
                onChange={(e) => set({ timezone: e.target.value })}
                className={INPUT}
                {...inv("tpl-tz", "timezone")}
              />
            </Field>
          </div>
          <Field
            id="tpl-about"
            label={t("templates.form.about")}
            hint={t("templates.form.aboutHint")}
            error={err("description")}
          >
            <textarea
              id="tpl-about"
              rows={2}
              value={d.description}
              onChange={(e) => set({ description: e.target.value })}
              className="w-full rounded-control border border-border-strong bg-surface px-2.5 py-1.5 text-base text-fg aria-invalid:border-critical"
              {...inv("tpl-about", "description")}
            />
          </Field>
          <fieldset className="flex flex-col gap-2">
            <legend className="text-sm font-medium text-fg">{t("templates.form.hours")}</legend>
            <p className="text-xs text-fg-2">{t("templates.form.hoursHint")}</p>
            <div className="grid gap-x-3 gap-y-1.5 sm:grid-cols-2">
              {DAYS.map((day) => (
                <div key={day} className="grid grid-cols-[6rem_1fr] items-center gap-2">
                  <label htmlFor={`tpl-h-${day}-in`} className="text-sm text-fg-2">
                    {t(`spaces.day.${day}`)}
                  </label>
                  <input
                    id={`tpl-h-${day}-in`}
                    value={d.hours[day]}
                    placeholder={t("spaces.closed")}
                    onChange={(e) => set({ hours: { ...d.hours, [day]: e.target.value } })}
                    className={`num ${INPUT}`}
                    {...inv(`tpl-h-${day}`, `h-${day}`)}
                  />
                  {errors[`h-${day}`] ? (
                    <p id={`tpl-h-${day}-err`} className="col-start-2 text-xs text-critical-fg">
                      {err(`h-${day}`)}
                    </p>
                  ) : null}
                </div>
              ))}
            </div>
          </fieldset>
          <VariablesField d={d} set={set} errors={errors} />
          <RulesField d={d} set={set} errors={errors} />
          <PolicyFields d={d} set={set} errors={errors} />
          <div className="sticky bottom-0 -mx-(--pad-card) flex justify-end gap-2 border-t border-border bg-surface px-(--pad-card) py-2">
            <Button type="button" variant="outline" onClick={() => onDone()}>
              {t("templates.form.cancel")}
            </Button>
            <Button type="submit" disabled={save.isPending}>
              {editing ? t("templates.form.save") : t("templates.form.create")}
            </Button>
          </div>
        </form>
      </SheetContent>
    </Sheet>
  );
}
