// Piezas del editor y la lista de reglas: grupo de opciones con radios nativos (teclado de flechas del navegador),
// interruptor accesible y fila de una regla. Base: tarjeta de regla del MVP (RuleCard), compactada a una fila.
import { BellRing, Check, ChevronRight, Hourglass } from "lucide-react";
import type { ReactNode } from "react";
import { t } from "../../i18n";
import { cn } from "../../lib/cn";
import { SEVERITY, type Message, type VariableInfo } from "./model";
import { text } from "./parts";
import { ruleCause, toBody, type RuleDraft } from "./rules";

export const INPUT_FOCUS =
  "outline-none transition-colors duration-(--dur-fast) ease-spazia hover:bg-hover focus-visible:border-accent focus-visible:ring-2 focus-visible:ring-(--ring) motion-reduce:transition-none";

interface Choice<T extends string> {
  value: T;
  label: string;
}

/** Opciones excluyentes como botones segmentados; el radio nativo conserva la semántica y el teclado. */
export function ChoiceGroup<T extends string>({
  name,
  legend,
  value,
  options,
  onChange,
  hint,
  error,
  firstId,
}: {
  name: string;
  legend: string;
  value: T;
  options: Choice<T>[];
  onChange: (v: T) => void;
  hint?: string;
  error?: Message | null;
  firstId?: string;
}) {
  const notas = [hint ? `${name}-h` : "", error ? `${name}-e` : ""].filter(Boolean).join(" ") || undefined;
  return (
    <fieldset className="flex min-w-0 flex-col gap-1" aria-describedby={notas}>
      <legend className="mb-1 text-sm font-medium text-fg">{legend}</legend>
      <div className="flex flex-wrap gap-1">
        {options.map((o, i) => (
          <label
            key={o.value}
            className={cn(
              "inline-flex min-h-(--control-h) cursor-pointer items-center rounded-control border px-3 text-sm transition-[background-color,border-color,transform] duration-(--dur-fast) ease-spazia active:scale-[0.98] motion-reduce:transition-none motion-reduce:active:scale-100",
              "has-[input:focus-visible]:ring-2 has-[input:focus-visible]:ring-(--ring)",
              value === o.value
                ? "border-accent bg-accent-soft font-medium text-fg"
                : "border-border-strong bg-surface text-fg-2 hover:bg-hover hover:text-fg",
            )}
          >
            <input
              type="radio"
              id={i === 0 ? firstId : undefined}
              name={name}
              value={o.value}
              checked={value === o.value}
              onChange={() => onChange(o.value)}
              className="sr-only"
            />
            {value === o.value ? <Check size={14} aria-hidden="true" className="mr-1 shrink-0 text-accent" /> : null}
            {o.label}
          </label>
        ))}
      </div>
      {hint ? (
        <p id={`${name}-h`} className="text-xs text-fg-3">
          {hint}
        </p>
      ) : null}
      {error ? (
        <p id={`${name}-e`} className="text-xs text-critical-fg">
          {t(error.key, error.params)}
        </p>
      ) : null}
    </fieldset>
  );
}

/** Interruptor con rol `switch`, rótulo y ayuda enlazados (mismo dibujo que las preferencias del perfil). */
export function RuleSwitch({
  id,
  checked,
  label,
  hint,
  onChange,
  className,
}: {
  id: string;
  checked: boolean;
  label: string;
  hint: string;
  onChange: (v: boolean) => void;
  className?: string;
}) {
  return (
    <div
      className={cn("flex items-start justify-between gap-3 rounded-control border border-border px-3 py-2", className)}
    >
      <div className="flex min-w-0 flex-col">
        <label htmlFor={id} className="text-sm font-medium text-fg">
          {label}
        </label>
        <p id={`${id}-h`} className="text-xs text-fg-2">
          {hint}
        </p>
      </div>
      <button
        id={id}
        type="button"
        role="switch"
        aria-checked={checked}
        aria-describedby={`${id}-h`}
        onClick={() => onChange(!checked)}
        className={cn(
          "relative mt-0.5 h-5 w-9 shrink-0 rounded-full border transition-colors duration-(--dur-fast) ease-spazia focus-visible:ring-2 focus-visible:ring-(--ring) focus-visible:outline-none motion-reduce:transition-none",
          checked ? "border-accent bg-accent" : "border-border-strong bg-sunken",
        )}
      >
        <span
          aria-hidden="true"
          className={cn(
            "absolute top-0.5 left-0.5 size-3.5 rounded-full bg-surface shadow-card transition-transform duration-(--dur-base) ease-spazia motion-reduce:transition-none",
            checked ? "translate-x-4" : "translate-x-0",
          )}
        />
      </button>
    </div>
  );
}

/** Fila de una regla: condición, severidad, permanencia, aviso en el lugar y si está activa. */
export function RuleLine({
  cause,
  severity,
  hold,
  escalation,
  localAlarm,
  enabled,
}: {
  cause: string;
  severity: ReactNode;
  hold: string;
  escalation: string;
  localAlarm: string | null;
  enabled: boolean;
}) {
  return (
    <span className="flex min-h-9 items-center gap-2 px-2 py-1.5">
      <span className="flex min-w-0 flex-1 flex-col gap-0.5">
        <span className={cn("truncate text-sm font-medium", enabled ? "text-fg" : "text-fg-2")}>{cause}</span>
        <span className="flex flex-wrap items-center gap-x-3 gap-y-0.5 text-xs text-fg-2">
          <span className="inline-flex items-center gap-1">
            <Hourglass size={12} aria-hidden="true" />
            {hold}
          </span>
          <span className="num">{escalation}</span>
          {localAlarm ? (
            <span className="inline-flex items-center gap-1">
              <BellRing size={12} aria-hidden="true" />
              {localAlarm}
            </span>
          ) : null}
        </span>
      </span>
      <span className="flex shrink-0 items-center gap-1.5">
        {severity}
        <span
          className={cn(
            "rounded-chip px-1.5 py-0.5 text-xs font-medium",
            enabled ? "bg-ok-bg text-ok-fg" : "bg-nodata-bg text-nodata-fg",
          )}
        >
          {t(enabled ? "alerts.rules.enabled" : "alerts.rules.disabled")}
        </span>
        <ChevronRight size={14} aria-hidden="true" className="text-fg-3" />
      </span>
    </span>
  );
}

/** Vista previa en palabras de lo que hará la regla, con el borrador tal como está. */
export function RulePreview({ d, info }: { d: RuleDraft; info: VariableInfo | undefined }) {
  const body = toBody(d);
  const n = Number(body.hold_seconds) / 60;
  const hold =
    n > 0 ? t("alerts.rules.preview.holdFor", { n: Math.round(n * 100) / 100 }) : t("alerts.rules.preview.instant");
  const severidad = t(SEVERITY[d.severity].key).toLocaleLowerCase("es");
  const causa = ruleCause(body, info, "preview");
  const frase =
    d.source === "node_silence"
      ? t("alerts.rules.preview.node", { severity: severidad, hold })
      : causa
        ? t("alerts.rules.preview.variable", { severity: severidad, cause: text(causa), hold })
        : t("alerts.rules.preview.incomplete");
  return (
    <section aria-live="polite" className="flex flex-col gap-0.5 rounded-control bg-sunken p-2 text-sm">
      <h3 className="text-xs font-medium text-fg-2">{t("alerts.rules.form.preview")}</h3>
      <p className="text-fg">{frase}</p>
    </section>
  );
}
