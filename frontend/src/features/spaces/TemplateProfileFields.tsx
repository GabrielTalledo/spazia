// Partes del perfil de una plantilla (FE-81, SPEC-030 R5): variables que se miden, reglas de alerta por variable y
// política de reservas. Opciones cerradas para variable, condición e importancia; solo el umbral y los minutos se escriben.
import { Plus, Trash2 } from "lucide-react";
import { Button } from "../../components/ui/Button";
import { Field } from "../../components/ui/Field";
import { t } from "../../i18n";
import { cn } from "../../lib/cn";
import { NativeSelect } from "./NativeSelect";
import {
  POLICY_FIELDS,
  VARIABLES,
  newRule,
  variableKey,
  type Errors,
  type RuleDraft,
  type TemplateDraft,
} from "./TemplateModel";

export const INPUT =
  "h-(--control-h) w-full rounded-control border border-border-strong bg-surface px-2.5 text-base text-fg aria-invalid:border-critical";

type Set = (c: Partial<TemplateDraft>) => void;
const err = (e: Errors, k: string) => (e[k] ? t(e[k].key, e[k].params) : undefined);
const inv = (e: Errors, id: string, k: string) => ({
  "aria-invalid": Boolean(e[k]) || undefined,
  "aria-describedby": e[k] ? `${id}-err` : undefined,
});

export function VariablesField({ d, set, errors }: { d: TemplateDraft; set: Set; errors: Errors }) {
  const toggle = (code: string, on: boolean) =>
    set({ variables: on ? [...d.variables, code] : d.variables.filter((v) => v !== code) });
  return (
    <fieldset className="flex flex-col gap-1.5" aria-describedby={errors.variables ? "tpl-vars-err" : undefined}>
      <legend className="text-sm font-medium text-fg">{t("templates.form.variables")}</legend>
      <div className="flex flex-wrap gap-1.5">
        {VARIABLES.map((v) => {
          const on = d.variables.includes(v.code);
          return (
            <label
              key={v.code}
              className={cn(
                "inline-flex h-(--control-h) cursor-pointer items-center gap-2 rounded-control border px-2.5 text-sm transition-colors duration-(--dur-fast) has-focus-visible:ring-2 has-focus-visible:ring-(--ring)",
                on ? "border-accent bg-accent-soft text-fg" : "border-border-strong text-fg-2 hover:text-fg",
              )}
            >
              <input
                type="checkbox"
                checked={on}
                onChange={(e) => toggle(v.code, e.target.checked)}
                className="size-4 accent-(--accent)"
              />
              {t(v.key)}
            </label>
          );
        })}
      </div>
      {errors.variables ? (
        <p id="tpl-vars-err" className="text-xs text-critical-fg">
          {err(errors, "variables")}
        </p>
      ) : null}
    </fieldset>
  );
}

function RuleRow({ i, r, d, set, errors }: { i: number; r: RuleDraft; d: TemplateDraft; set: Set; errors: Errors }) {
  const change = (c: Partial<RuleDraft>) => set({ rules: d.rules.map((x, j) => (j === i ? { ...x, ...c } : x)) });
  const id = (k: string) => `tpl-r${i}-${k}`;
  const choices = d.variables.includes(r.variable) ? d.variables : [r.variable, ...d.variables];
  return (
    <li className="grid grid-cols-2 items-end gap-2 rounded-inner border border-border bg-surface p-2 starting:opacity-0 transition-opacity duration-(--dur-base) sm:grid-cols-[1.3fr_1fr_0.8fr_0.8fr_1fr_auto]">
      <Field id={id("var")} label={t("templates.form.ruleVariable")} error={err(errors, `rule-${i}-variable`)}>
        <NativeSelect
          id={id("var")}
          value={r.variable}
          onChange={(e) => change({ variable: e.target.value })}
          {...inv(errors, id("var"), `rule-${i}-variable`)}
        >
          {choices.map((v) => (
            <option key={v} value={v}>
              {t(variableKey(v))}
            </option>
          ))}
        </NativeSelect>
      </Field>
      <Field id={id("op")} label={t("templates.form.ruleOperator")}>
        <NativeSelect
          id={id("op")}
          value={r.operator}
          onChange={(e) => change({ operator: e.target.value as RuleDraft["operator"] })}
        >
          <option value="gt">{t("templates.form.gt")}</option>
          <option value="lt">{t("templates.form.lt")}</option>
        </NativeSelect>
      </Field>
      <Field id={id("thr")} label={t("templates.form.ruleThreshold")} error={err(errors, `rule-${i}-threshold`)}>
        <input
          id={id("thr")}
          inputMode="decimal"
          value={r.threshold}
          onChange={(e) => change({ threshold: e.target.value })}
          className={`num ${INPUT}`}
          {...inv(errors, id("thr"), `rule-${i}-threshold`)}
        />
      </Field>
      <Field id={id("dur")} label={t("templates.form.ruleDuration")} error={err(errors, `rule-${i}-duration`)}>
        <input
          id={id("dur")}
          inputMode="numeric"
          value={r.duration}
          onChange={(e) => change({ duration: e.target.value })}
          className={`num ${INPUT}`}
          {...inv(errors, id("dur"), `rule-${i}-duration`)}
        />
      </Field>
      <Field id={id("sev")} label={t("templates.form.ruleSeverity")}>
        <NativeSelect
          id={id("sev")}
          value={r.severity}
          onChange={(e) => change({ severity: e.target.value as RuleDraft["severity"] })}
        >
          {(["low", "medium", "high"] as const).map((s) => (
            <option key={s} value={s}>
              {t(`templates.form.${s}`)}
            </option>
          ))}
        </NativeSelect>
      </Field>
      <Button
        type="button"
        variant="ghost"
        size="icon"
        aria-label={t("templates.form.removeRule", { n: i + 1 })}
        onClick={() => set({ rules: d.rules.filter((_, j) => j !== i) })}
      >
        <Trash2 size={14} aria-hidden="true" />
      </Button>
    </li>
  );
}

export function RulesField({ d, set, errors }: { d: TemplateDraft; set: Set; errors: Errors }) {
  return (
    <fieldset className="flex flex-col gap-1.5">
      <legend className="text-sm font-medium text-fg">{t("templates.form.rules")}</legend>
      <p className="text-xs text-fg-2">{t("templates.form.rulesHint")}</p>
      {d.rules.length === 0 ? <p className="text-sm text-fg-2">{t("templates.form.noRules")}</p> : null}
      <ol className="flex flex-col gap-1.5">
        {d.rules.map((r, i) => (
          <RuleRow key={i} i={i} r={r} d={d} set={set} errors={errors} />
        ))}
      </ol>
      <Button
        type="button"
        variant="outline"
        className="w-fit"
        disabled={d.rules.length >= 24 || d.variables.length === 0}
        onClick={() => set({ rules: [...d.rules, newRule(d.variables[0])] })}
      >
        <Plus size={14} aria-hidden="true" />
        {t("templates.form.addRule")}
      </Button>
    </fieldset>
  );
}

export function PolicyFields({ d, set, errors }: { d: TemplateDraft; set: Set; errors: Errors }) {
  return (
    <fieldset className="flex flex-col gap-2">
      <legend className="text-sm font-medium text-fg">{t("templates.form.booking")}</legend>
      <label className="flex items-center gap-2 text-sm text-fg">
        <input
          type="checkbox"
          checked={d.reservable}
          onChange={(e) => set({ reservable: e.target.checked })}
          className="size-4 accent-(--accent)"
        />
        {t("templates.form.reservable")}
      </label>
      <p className="text-xs text-fg-2">{t("templates.form.bookingHint")}</p>
      <div className="grid gap-2 sm:grid-cols-3">
        {POLICY_FIELDS.map(({ field, key }) => (
          <Field key={field} id={`tpl-p-${field}`} label={t(key)} error={err(errors, field)}>
            <input
              id={`tpl-p-${field}`}
              inputMode="numeric"
              value={d.policy[field]}
              onChange={(e) => set({ policy: { ...d.policy, [field]: e.target.value } })}
              className={`num ${INPUT}`}
              {...inv(errors, `tpl-p-${field}`, field)}
            />
          </Field>
        ))}
      </div>
      <div className="flex flex-wrap gap-x-4 gap-y-1">
        <label className="flex items-center gap-2 text-sm text-fg">
          <input
            type="checkbox"
            checked={d.waitlist}
            onChange={(e) => set({ waitlist: e.target.checked })}
            className="size-4 accent-(--accent)"
          />
          {t("templates.policy.waitlist")}
        </label>
        <label className="flex items-center gap-2 text-sm text-fg">
          <input
            type="checkbox"
            checked={d.checkIn}
            onChange={(e) => set({ checkIn: e.target.checked })}
            className="size-4 accent-(--accent)"
          />
          {t("templates.policy.checkIn")}
        </label>
      </div>
    </fieldset>
  );
}
