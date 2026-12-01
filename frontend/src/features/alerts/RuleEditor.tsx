// Editor de una regla de alerta (FE-43, FE-100, RF-12): qué vigila, condición y límites con su unidad, margen para cerrar,
// permanencia, severidad, escalamiento, aviso en el lugar y si está activa, con vista previa en palabras. Valida en línea como
// el contrato y traduce el rechazo del núcleo por campo. Base: hoja de edición de reglas del MVP (RuleSheet), adaptada.
import { Save, X } from "lucide-react";
import { useEffect, useId, useRef, useState, type ReactNode } from "react";
import { ProblemError } from "../../api/http";
import { Button } from "../../components/ui/Button";
import { t } from "../../i18n";
import { cn } from "../../lib/cn";
import { NativeSelect } from "../spaces/NativeSelect";
import { describedBy, Field, FIELD, Notice } from "../bookings/parts";
import type { AlertRule } from "./api";
import { useSaveAlertRule } from "./hooks";
import { LOCAL_ALARM, SEVERITIES, SEVERITY, type Message, type VariableInfo } from "./model";
import { ChoiceGroup, INPUT_FOCUS, RulePreview, RuleSwitch } from "./ruleParts";
import { RuleSimulation } from "./RuleSimulation";
import {
  draftFromRule,
  newDraft,
  TEMPLATE_KEY,
  templatesFor,
  CONSEQUENCE_MAX,
  RESPONSE_STEPS_MAX,
  ESCALATION_MAX,
  ESCALATION_MIN,
  hasErrors,
  LOCAL_ALARMS,
  needsHigh,
  needsLow,
  OPERATOR_KEY,
  OPERATORS,
  saveProblem,
  serverErrors,
  toBody,
  validateDraft,
  type RuleDraft,
  type RuleErrors,
  type RuleField,
  type TemplateId,
} from "./rules";

type Variable = (codigo: string | null | undefined) => VariableInfo | undefined;

export interface RuleEditorProps {
  spaceId: string;
  rule: AlertRule | null;
  variables: readonly string[];
  variable: Variable;
  onDone: (hecho: Message) => void;
  onCancel: () => void;
}

const ORDEN: RuleField[] = [
  "variable",
  "low",
  "high",
  "hysteresis",
  "holdMinutes",
  "escalation",
  "localAlarm",
  "responseSteps",
  "consequence",
];

export function RuleEditor({ spaceId, rule, variables, variable, onDone, onCancel }: RuleEditorProps) {
  const id = useId();
  const titulo = useRef<HTMLHeadingElement>(null);
  const guardar = useSaveAlertRule(spaceId);
  const [d, setD] = useState<RuleDraft>(() => (rule ? draftFromRule(rule) : newDraft("blank", variables)));
  const [plantilla, setPlantilla] = useState<TemplateId>("blank");
  const [tocado, setTocado] = useState(false);
  const [delServidor, setDelServidor] = useState<RuleErrors>({});
  const [aviso, setAviso] = useState<Message | null>(null);
  useEffect(() => titulo.current?.focus(), []);

  const locales = validateDraft(d, variables);
  const errores: RuleErrors = tocado ? { ...delServidor, ...locales } : delServidor;
  const cambiar = <K extends keyof RuleDraft>(k: K, v: RuleDraft[K]) => {
    setD((x) => ({ ...x, [k]: v }));
    setDelServidor({});
  };
  const fid = (f: RuleField) => `${id}-${f}`;

  /** Marca los errores del borrador y lleva el foco al primero; vale para guardar y para probar. */
  const revisar = () => {
    setTocado(true);
    setAviso(null);
    if (!hasErrors(locales)) return true;
    const primero = ORDEN.find((f) => locales[f]);
    if (primero) document.getElementById(fid(primero))?.focus();
    setAviso({ key: "alerts.rules.form.fixErrors" });
    return false;
  };

  const enviar = () => {
    if (!revisar()) return;
    guardar.mutate(
      { ruleId: rule?.alert_rule_id ?? null, body: toBody(d) },
      {
        onSuccess: () => onDone({ key: rule ? "alerts.rules.done.updated" : "alerts.rules.done.created" }),
        onError: (e) => {
          const campos = e instanceof ProblemError ? serverErrors(e.problem.errors) : {};
          setDelServidor(campos);
          setAviso({ key: saveProblem(e instanceof ProblemError ? e.status : 0) });
          const primero = ORDEN.find((f) => campos[f]);
          if (primero) document.getElementById(fid(primero))?.focus();
        },
      },
    );
  };

  const info = d.source === "variable" ? variable(d.variable) : undefined;
  const unidad = info?.unit ? t("alerts.rules.form.unit", { unit: info.unit }) : undefined;
  const props = { d, errores, fid, cambiar };

  return (
    <article
      aria-labelledby={`${id}-t`}
      className="datum-flash flex flex-col gap-3 rounded-card border border-border bg-surface p-(--pad-card)"
    >
      <header className="flex items-start justify-between gap-2">
        <h2 ref={titulo} id={`${id}-t`} tabIndex={-1} className="text-base font-semibold text-fg outline-none">
          {t(rule ? "alerts.rules.form.editTitle" : "alerts.rules.form.newTitle")}
        </h2>
        <Button variant="ghost" onClick={onCancel} aria-label={t("alerts.rules.form.close")}>
          <X size={16} aria-hidden="true" />
        </Button>
      </header>
      <form
        noValidate
        className="flex flex-col gap-3"
        onSubmit={(e) => {
          e.preventDefault();
          enviar();
        }}
      >
        {rule ? null : (
          <ChoiceGroup
            name={`${id}-tpl`}
            legend={t("alerts.rules.template.label")}
            value={plantilla}
            options={templatesFor(variables).map((p) => ({ value: p, label: t(TEMPLATE_KEY[p]) }))}
            onChange={(p) => {
              setPlantilla(p);
              setD(newDraft(p, variables));
              setDelServidor({});
              setTocado(false);
            }}
          />
        )}
        <ChoiceGroup
          name={`${id}-src`}
          legend={t("alerts.rules.form.source")}
          value={d.source}
          options={[
            { value: "variable", label: t("alerts.rules.form.sourceVariable") },
            { value: "node_silence", label: t("alerts.rules.form.sourceNode") },
          ]}
          onChange={(v) => cambiar("source", v)}
        />
        {d.source === "variable" ? (
          <Condicion {...props} variables={variables} variable={variable} unidad={unidad} />
        ) : null}
        <Comportamiento {...props} />
        <Procedimiento {...props} />
        <RulePreview d={d} info={info} />
        <RuleSimulation
          spaceId={spaceId}
          body={{ ...toBody(d), alert_rule_id: rule?.alert_rule_id }}
          info={info}
          ready={revisar}
        />
        {aviso ? <Notice kind="error" message={aviso} /> : null}
        <div className="flex flex-wrap gap-2 border-t border-border pt-3">
          <Button type="submit" disabled={guardar.isPending}>
            <Save size={16} aria-hidden="true" />
            {t(guardar.isPending ? "alerts.rules.form.saving" : "alerts.rules.form.save")}
          </Button>
          <Button variant="ghost" onClick={onCancel} disabled={guardar.isPending}>
            {t("alerts.rules.form.cancel")}
          </Button>
        </div>
      </form>
    </article>
  );
}

interface SectionProps {
  d: RuleDraft;
  errores: RuleErrors;
  fid: (f: RuleField) => string;
  cambiar: <K extends keyof RuleDraft>(k: K, v: RuleDraft[K]) => void;
}

function NumberInput({
  f,
  value,
  onChange,
  hint,
  p,
}: {
  f: RuleField;
  value: string;
  onChange: (v: string) => void;
  hint: boolean;
  p: SectionProps;
}) {
  const id = p.fid(f);
  return (
    <input
      id={id}
      inputMode="decimal"
      autoComplete="off"
      value={value}
      onChange={(e) => onChange(e.target.value)}
      aria-invalid={p.errores[f] ? true : undefined}
      aria-describedby={describedBy(id, hint, Boolean(p.errores[f]))}
      className={cn(FIELD, INPUT_FOCUS, "num w-full")}
    />
  );
}

function Condicion(p: SectionProps & { variables: readonly string[]; variable: Variable; unidad?: string }) {
  const { d, errores, fid, cambiar } = p;
  const limite = (f: "low" | "high", label: string): ReactNode => (
    <Field id={fid(f)} label={label} hint={p.unidad} error={errores[f]}>
      <NumberInput f={f} value={d[f]} onChange={(v) => cambiar(f, v)} hint={Boolean(p.unidad)} p={p} />
    </Field>
  );
  const unico = d.operator !== "outside";
  return (
    <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
      <Field id={fid("variable")} label={t("alerts.rules.form.variable")} error={errores.variable}>
        <NativeSelect
          id={fid("variable")}
          value={d.variable}
          onChange={(e) => cambiar("variable", e.target.value)}
          aria-invalid={errores.variable ? true : undefined}
          aria-describedby={describedBy(fid("variable"), false, Boolean(errores.variable))}
        >
          {d.variable && !p.variables.includes(d.variable) ? (
            <option value={d.variable}>{p.variable(d.variable)?.name}</option>
          ) : null}
          {p.variables.map((v) => (
            <option key={v} value={v}>
              {p.variable(v)?.name}
            </option>
          ))}
        </NativeSelect>
      </Field>
      <Field id={`${fid("variable")}-op`} label={t("alerts.rules.form.operator")}>
        <NativeSelect
          id={`${fid("variable")}-op`}
          value={d.operator}
          onChange={(e) => cambiar("operator", e.target.value as RuleDraft["operator"])}
        >
          {OPERATORS.map((o) => (
            <option key={o} value={o}>
              {t(OPERATOR_KEY[o])}
            </option>
          ))}
        </NativeSelect>
      </Field>
      {needsLow(d.operator) ? limite("low", t(unico ? "alerts.rules.form.limit" : "alerts.rules.form.low")) : null}
      {needsHigh(d.operator) ? limite("high", t(unico ? "alerts.rules.form.limit" : "alerts.rules.form.high")) : null}
      <Field
        id={fid("hysteresis")}
        label={t("alerts.rules.form.hysteresis")}
        hint={t("alerts.rules.form.hysteresisHint")}
        error={errores.hysteresis}
        className="sm:col-span-2"
      >
        <NumberInput f="hysteresis" value={d.hysteresis} onChange={(v) => cambiar("hysteresis", v)} hint p={p} />
      </Field>
    </div>
  );
}

function Comportamiento(p: SectionProps) {
  const { d, errores, fid, cambiar } = p;
  return (
    <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
      <Field
        id={fid("holdMinutes")}
        label={t("alerts.rules.form.hold")}
        hint={t(d.source === "variable" ? "alerts.rules.form.holdHint" : "alerts.rules.form.holdNodeHint")}
        error={errores.holdMinutes}
      >
        <NumberInput f="holdMinutes" value={d.holdMinutes} onChange={(v) => cambiar("holdMinutes", v)} hint p={p} />
      </Field>
      <Field
        id={fid("escalation")}
        label={t("alerts.rules.form.escalation")}
        hint={t("alerts.rules.form.escalationHint", { min: ESCALATION_MIN, max: ESCALATION_MAX })}
        error={errores.escalation}
      >
        <NumberInput f="escalation" value={d.escalation} onChange={(v) => cambiar("escalation", v)} hint p={p} />
      </Field>
      <div className="sm:col-span-2">
        <ChoiceGroup
          name={`${fid("variable")}-sev`}
          legend={t("alerts.rules.form.severity")}
          value={d.severity}
          options={SEVERITIES.map((s) => ({ value: s, label: t(SEVERITY[s].key) }))}
          onChange={(v) => cambiar("severity", v)}
          hint={d.severity === "high" ? t("alerts.rules.form.highNever") : undefined}
        />
      </div>
      <div className="sm:col-span-2">
        <ChoiceGroup
          name={fid("localAlarm")}
          legend={t("alerts.rules.form.localAlarm")}
          value={d.localAlarm}
          options={LOCAL_ALARMS.map((a) => ({ value: a, label: t(LOCAL_ALARM[a]) }))}
          onChange={(v) => cambiar("localAlarm", v)}
          hint={t("alerts.rules.form.localAlarmHint")}
          error={errores.localAlarm}
          firstId={fid("localAlarm")}
        />
      </div>
      <RuleSwitch
        id={`${fid("variable")}-on`}
        className="sm:col-span-2"
        checked={d.enabled}
        label={t("alerts.rules.form.enabled")}
        hint={t("alerts.rules.form.enabledHint")}
        onChange={(v) => cambiar("enabled", v)}
      />
    </div>
  );
}

/** Procedimiento de respuesta opcional de la regla (CAMBIO-019): se muestra en la alerta y viaja en sus avisos. */
function Procedimiento(p: SectionProps) {
  const { d, errores, fid, cambiar } = p;
  const campo = (f: "responseSteps" | "consequence", label: string, hint: string, max: number, rows: number) => (
    <Field id={fid(f)} label={label} hint={hint} error={errores[f]}>
      <textarea
        id={fid(f)}
        rows={rows}
        maxLength={max}
        value={d[f]}
        onChange={(e) => cambiar(f, e.target.value)}
        aria-invalid={errores[f] ? true : undefined}
        aria-describedby={describedBy(fid(f), true, Boolean(errores[f]))}
        className={cn(
          INPUT_FOCUS,
          "w-full rounded-control border border-border-strong bg-surface px-2 py-1.5 text-base text-fg aria-invalid:border-critical",
        )}
      />
    </Field>
  );
  return (
    <fieldset className="flex flex-col gap-3 border-t border-border pt-3">
      <legend className="text-sm font-semibold text-fg">{t("alerts.rules.form.procedure")}</legend>
      {campo(
        "responseSteps",
        t("alerts.rules.form.responseSteps"),
        t("alerts.rules.form.responseStepsHint", { max: RESPONSE_STEPS_MAX }),
        RESPONSE_STEPS_MAX,
        4,
      )}
      {campo(
        "consequence",
        t("alerts.rules.form.consequence"),
        t("alerts.rules.form.consequenceHint", { max: CONSEQUENCE_MAX }),
        CONSEQUENCE_MAX,
        2,
      )}
    </fieldset>
  );
}
